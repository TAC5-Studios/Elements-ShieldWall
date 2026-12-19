package com.tac5studios.elementsshieldwall.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Io;
import com.tac5studios.elementsshieldwall.core.Logs;
import com.tac5studios.elementsshieldwall.core.Punish;
import com.tac5studios.elementsshieldwall.data.Record;
import com.tac5studios.elementsshieldwall.data.Records;
import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * /shieldwall web: the infraction page. Same flow as the Nexus editor: the records are encrypted here, the relay
 * only holds the encrypted copy, the key lives in the link's # part. Changes made on the page (pardon, clear strikes)
 * come back once and apply here automatically.
 */
@SuppressWarnings("resource") // the poller lives for the whole server run
public final class RecordsWeb {

    private static final String RELAY = "https://nexus-editor-relay.tempest-a2e.workers.dev";
    private static final String PAGE = "https://tac5-studios.github.io/shieldwall-records/";
    private static final SecureRandom RANDOM = new SecureRandom();

    private record Session(String id, String token, byte[] key, long expires, UUID owner, String ownerName, ScheduledFuture<?>[] task) {}

    private static Session current;
    private static ScheduledExecutorService poller;

    private RecordsWeb() {}

    public static int open(CommandSourceStack src) {
        if (!Features.on("web_page")) {
            src.sendFailure(Text.color("&cThe infraction page is turned off in features.toml."));
            return 0;
        }
        MinecraftServer server = src.getServer();
        JsonObject data = build();
        byte[] key = new byte[32];
        RANDOM.nextBytes(key);
        byte[] body;
        try {
            body = encrypt(key, data.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            src.sendFailure(Text.color("&cCouldn't prepare the page: " + e.getMessage()));
            return 0;
        }
        close();
        UUID owner = src.getPlayer() == null ? null : src.getPlayer().getUUID();
        String ownerName = src.getTextName();
        int minutes = Math.max(1, Math.min(60, Cfg.PUNISH.num("web_minutes", 15)));
        src.sendSuccess(() -> Text.color("&7Opening the infraction page..."), false);
        HttpRequest req = HttpRequest.newBuilder(URI.create(RELAY + "/session?minutes=" + minutes)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/octet-stream").header("User-Agent", Io.userAgent())
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        Io.HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((res, err) -> server.execute(() -> {
            if (err != null) {
                tell(server, owner, src, "&cThe page relay can't be reached right now. Use /shieldwall history and pardon in game.");
                return;
            }
            if (res.statusCode() == 429) {
                tell(server, owner, src, "&cOnly one session can be opened per minute. Try again shortly.");
                return;
            }
            if (res.statusCode() != 200) {
                tell(server, owner, src, "&cThe relay refused the session (" + res.statusCode() + ").");
                return;
            }
            JsonObject r = JsonParser.parseString(res.body()).getAsJsonObject();
            String id = r.get("id").getAsString();
            String token = r.get("token").getAsString();
            long expires = System.currentTimeMillis() + r.get("expires_in").getAsLong() * 1000L;
            ScheduledFuture<?>[] task = new ScheduledFuture<?>[1];
            current = new Session(id, token, key, expires, owner, ownerName, task);
            task[0] = poller().scheduleWithFixedDelay(() -> poll(server), 5, 5, TimeUnit.SECONDS);
            String link = PAGE + "#" + id + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(key);
            Component click = Component.literal("[Open the infraction page]").withStyle(s -> s.withColor(ChatFormatting.AQUA).withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, link))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Opens in your browser"))));
            ServerPlayer p = owner == null ? null : server.getPlayerList().getPlayer(owner);
            if (p != null) {
                p.sendSystemMessage(click);
                p.sendSystemMessage(Text.color("&7The link works once, on one device, for " + minutes + " minutes. Don't share it. Changes saved on the page apply here."));
            } else {
                com.tac5studios.elementsshieldwall.ElementsShieldWall.LOGGER.info("[ShieldWall] Infraction page (works once, {} minutes): {}", minutes, link);
            }
        }));
        return 1;
    }

    public static void close() {
        Session s = current;
        current = null;
        if (s == null) return;
        if (s.task()[0] != null) s.task()[0].cancel(false);
        HttpRequest req = HttpRequest.newBuilder(URI.create(RELAY + "/session/" + s.id())).timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + s.token()).DELETE().build();
        Io.HTTP.sendAsync(req, HttpResponse.BodyHandlers.discarding());
    }

    public static void stop() {
        close();
        if (poller != null) poller.shutdownNow();
        poller = null;
    }

    private static void poll(MinecraftServer server) {
        Session s = current;
        if (s == null) return;
        if (System.currentTimeMillis() > s.expires() + 60_000) {
            server.execute(() -> {
                if (current != s) return;
                close();
                tell(server, s.owner(), null, "&7The infraction page expired without a Save. Nothing changed.");
            });
            return;
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(RELAY + "/session/" + s.id() + "/result")).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + s.token()).GET().build();
        HttpResponse<byte[]> res;
        try {
            res = Io.HTTP.send(req, HttpResponse.BodyHandlers.ofByteArray());
        } catch (Exception e) {
            return;
        }
        if (res.statusCode() == 202) return;
        if (res.statusCode() == 404 || res.statusCode() == 410) {
            server.execute(() -> {
                if (current != s) return;
                current = null;
                if (s.task()[0] != null) s.task()[0].cancel(false);
                tell(server, s.owner(), null, "&7The infraction page closed without a Save. Nothing changed.");
            });
            return;
        }
        if (res.statusCode() != 200) return;
        current = null;
        if (s.task()[0] != null) s.task()[0].cancel(false);
        JsonObject result;
        try {
            result = JsonParser.parseString(new String(decrypt(s.key(), res.body()), StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            server.execute(() -> tell(server, s.owner(), null, "&cThe page sent something that couldn't be read. Nothing changed."));
            return;
        }
        server.execute(() -> {
            for (String line : apply(result, s.ownerName())) tell(server, s.owner(), null, line);
        });
    }

    /** {"changes":[{"uuid":"...","op":"pardon","level":0..4} | {"uuid":"...","op":"clear"}]} */
    static List<String> apply(JsonObject result, String by) {
        List<String> out = new ArrayList<>();
        JsonArray changes = result.has("changes") ? result.getAsJsonArray("changes") : new JsonArray();
        int done = 0;
        for (JsonElement e : changes) {
            try {
                JsonObject c = e.getAsJsonObject();
                Record r = Records.get(UUID.fromString(c.get("uuid").getAsString()));
                if (r == null) continue;
                String op = c.get("op").getAsString();
                switch (op) {
                    case "pardon" -> {
                        int level = c.has("level") ? c.get("level").getAsInt() : 0;
                        Punish.pardon(r, Math.max(0, Math.min(4, level)), by + " (web)");
                        out.add("&aPardoned " + r.name + (level > 0 ? " at level " + level : ""));
                        done++;
                    }
                    case "clear" -> {
                        if (r.jail != null) {
                            out.add("&c" + r.name + " is held for review: decide the case in game first.");
                            continue;
                        }
                        Punish.clear(r, by + " (web)");
                        out.add("&aCleared " + r.name + "'s record");
                        done++;
                    }
                    default -> {
                    }
                }
            } catch (RuntimeException ignored) {
            }
        }
        Logs.event("Infraction page saved by " + by + ": " + done + " changes");
        if (done == 0) out.add("&7The page was saved with no changes.");
        return out;
    }

    private static JsonObject build() {
        JsonObject o = new JsonObject();
        o.addProperty("v", 1);
        o.addProperty("server", Cfg.PUNISH.str("web_server_name", ""));
        JsonArray players = new JsonArray();
        for (Record r : Records.all()) {
            JsonObject p = new JsonObject();
            p.addProperty("uuid", r.uuid);
            p.addProperty("name", r.name);
            p.addProperty("nick", r.nickname);
            p.addProperty("banned", r.permBanned);
            p.addProperty("held", r.jail != null);
            JsonObject lv = new JsonObject();
            r.levels.forEach((k, v) -> {
                JsonObject l = new JsonObject();
                l.addProperty("strikes", v.strikes);
                l.addProperty("ladder", v.ladder);
                l.addProperty("last", v.lastStrike);
                lv.add(k, l);
            });
            p.add("levels", lv);
            JsonArray h = new JsonArray();
            for (Record.Infraction i : r.history) {
                JsonObject j = new JsonObject();
                j.addProperty("time", i.time);
                j.addProperty("check", i.check);
                j.addProperty("level", i.level);
                j.addProperty("strike", i.strike);
                j.addProperty("action", i.action);
                j.addProperty("detail", i.detail);
                j.addProperty("by", i.by);
                j.addProperty("pardoned", i.pardoned);
                h.add(j);
            }
            p.add("history", h);
            players.add(p);
        }
        o.add("players", players);
        return o;
    }

    private static ScheduledExecutorService poller() {
        if (poller == null || poller.isShutdown()) {
            poller = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "ShieldWall page");
                t.setDaemon(true);
                return t;
            });
        }
        return poller;
    }

    private static void tell(MinecraftServer server, UUID owner, CommandSourceStack src, String msg) {
        ServerPlayer p = owner == null ? null : server.getPlayerList().getPlayer(owner);
        if (p != null) p.sendSystemMessage(Text.color(msg));
        else if (src != null && src.getPlayer() == null) src.sendSystemMessage(Text.color(msg));
        else com.tac5studios.elementsshieldwall.ElementsShieldWall.LOGGER.info("[ShieldWall] {}", Text.color(msg).getString());
    }

    static byte[] encrypt(byte[] key, byte[] plain) throws Exception {
        byte[] iv = new byte[12];
        RANDOM.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plain);
        byte[] out = new byte[12 + ct.length];
        System.arraycopy(iv, 0, out, 0, 12);
        System.arraycopy(ct, 0, out, 12, ct.length);
        return out;
    }

    static byte[] decrypt(byte[] key, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, data, 0, 12));
        return c.doFinal(data, 12, data.length - 12);
    }
}
