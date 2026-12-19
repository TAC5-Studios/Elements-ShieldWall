package com.tac5studios.elementsshieldwall.join;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Io;
import com.tac5studios.elementsshieldwall.data.Json;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Looks up a client channel's namespace on Modrinth and CurseForge (CFWidget).
 * Found = a published mod (automatic bypass). None = zero return from both, confirmed twice.
 * An outage is never "none": the namespace stays pending and is checked again.
 */
public final class Lookup {

    private static final String MODRINTH = "https://api.modrinth.com/v2/";
    private static final String CFWIDGET = "https://api.cfwidget.com/minecraft/mc-mods/";

    public enum Result { FOUND, NONE, ERROR }

    public static class Saved {
        public Map<String, String[]> namespaces = new LinkedHashMap<>(); // ns -> {result, source, time, by}
    }

    private static Saved saved = new Saved();
    private static final Map<String, CompletableFuture<Result>> RUNNING = new ConcurrentHashMap<>();

    private Lookup() {}

    public static void load() {
        Saved s = Json.read(Json.dir().resolve("approved.json"), Saved.class);
        saved = s == null || s.namespaces == null ? new Saved() : s;
    }

    private static synchronized void save() {
        String text = Json.GSON.toJson(saved);
        Io.file(() -> Json.write(Json.dir().resolve("approved.json"), text));
    }

    public static synchronized String[] get(String ns) {
        return saved.namespaces.get(ns);
    }

    public static synchronized Map<String, String[]> all() {
        return new LinkedHashMap<>(saved.namespaces);
    }

    public static synchronized void set(String ns, String result, String source, String by) {
        saved.namespaces.put(ns, new String[]{result, source, String.valueOf(System.currentTimeMillis()), by});
        save();
    }

    public static synchronized boolean remove(String ns) {
        boolean had = saved.namespaces.remove(ns) != null;
        if (had) save();
        return had;
    }

    /** Check one namespace (cached). The callback runs on a web thread. */
    public static void check(String ns, Consumer<Result> done) {
        String[] s = get(ns);
        if (s != null && ("found".equals(s[0]) || "allowed".equals(s[0]))) {
            done.accept(Result.FOUND);
            return;
        }
        if (s != null && "denied".equals(s[0])) {
            done.accept(Result.NONE);
            return;
        }
        if (!Features.on("channel_lookup")) {
            done.accept(Result.ERROR);
            return;
        }
        CompletableFuture<Result> f = RUNNING.computeIfAbsent(ns, k -> CompletableFuture.supplyAsync(() -> confirmed(k), Io::web));
        f.whenComplete((r, t) -> {
            RUNNING.remove(ns);
            done.accept(t != null ? Result.ERROR : r);
        });
    }

    /** "None" only when two full runs a few seconds apart agree. Errors are retried up to 3 times. */
    private static Result confirmed(String ns) {
        Result first = withRetry(ns);
        if (first != Result.NONE) {
            if (first == Result.FOUND) return Result.FOUND;
            return Result.ERROR;
        }
        try {
            Thread.sleep(Cfg.JOIN.num("lookup.confirm_delay_ms", 3000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.ERROR;
        }
        Result second = withRetry(ns);
        if (second == Result.NONE) set(ns, "none", "modrinth+curseforge", "lookup");
        return second;
    }

    private static Result withRetry(String ns) {
        for (int i = 0; i < 3; i++) {
            Result r = once(ns);
            if (r != Result.ERROR) return r;
            try {
                Thread.sleep(1000L * (i + 1));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Result.ERROR;
            }
        }
        return Result.ERROR;
    }

    private static Result once(String ns) {
        String q = URLEncoder.encode(ns, StandardCharsets.UTF_8);
        // 1. Modrinth project by slug
        HttpResponse<String> r = http(MODRINTH + "project/" + q);
        if (r == null) return Result.ERROR;
        if (r.statusCode() == 200) {
            set(ns, "found", "modrinth", "lookup");
            return Result.FOUND;
        }
        if (r.statusCode() != 404) return Result.ERROR;
        // 2. Modrinth search: a hit whose slug or name matches the namespace
        r = http(MODRINTH + "search?limit=10&query=" + q);
        if (r == null || r.statusCode() != 200) return Result.ERROR;
        try {
            JsonArray hits = JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonArray("hits");
            for (JsonElement e : hits) {
                JsonObject h = e.getAsJsonObject();
                String slug = h.has("slug") ? h.get("slug").getAsString() : "";
                String title = h.has("title") ? h.get("title").getAsString() : "";
                if (same(slug, ns) || same(title, ns)) {
                    set(ns, "found", "modrinth:" + slug, "lookup");
                    return Result.FOUND;
                }
            }
        } catch (RuntimeException e) {
            return Result.ERROR;
        }
        // 3. CurseForge through CFWidget
        r = http(CFWIDGET + q);
        if (r == null) return Result.ERROR;
        if (r.statusCode() == 200) {
            try {
                JsonObject o = JsonParser.parseString(r.body()).getAsJsonObject();
                if (o.has("id")) {
                    set(ns, "found", "curseforge:" + o.get("id").getAsString(), "lookup");
                    return Result.FOUND;
                }
            } catch (RuntimeException e) {
                return Result.ERROR;
            }
        }
        if (r.statusCode() == 404) return Result.NONE;
        return Result.ERROR; // 202 (queued) and others: try again later
    }

    private static boolean same(String a, String ns) {
        return norm(a).equals(norm(ns));
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static HttpResponse<String> http(String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                    .header("User-Agent", Io.userAgent()).header("Accept", "application/json").GET().build();
            return Io.HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            return null;
        }
    }
}
