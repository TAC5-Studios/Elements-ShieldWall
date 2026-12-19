package com.tac5studios.elementsshieldwall.data;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.core.Io;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Player records: one file per player in records/, named by username with the nickname beside it.
 * The UUID is only kept inside the file.
 */
public final class Records {

    private static final Map<UUID, Record> CACHE = new ConcurrentHashMap<>();
    /** uuid -> current file. */
    private static final Map<UUID, Path> FILES = new ConcurrentHashMap<>();

    private Records() {}

    public static Path dir() {
        return Json.dir().resolve("records");
    }

    /** Server start: index every record file. */
    public static void load() {
        CACHE.clear();
        FILES.clear();
        Path d = dir();
        if (!Files.isDirectory(d)) return;
        try (Stream<Path> s = Files.list(d)) {
            s.filter(p -> p.getFileName().toString().endsWith(".json")).forEach(p -> {
                Record r = Json.read(p, Record.class);
                if (r == null || r.uuid == null) return;
                try {
                    UUID id = UUID.fromString(r.uuid);
                    CACHE.put(id, r);
                    FILES.put(id, p);
                } catch (IllegalArgumentException ignored) {
                }
            });
        } catch (IOException e) {
            ElementsShieldWall.LOGGER.error("[ShieldWall] Could not read records: {}", e.toString());
        }
    }

    public static Record get(UUID id) {
        return CACHE.get(id);
    }

    /** The record, created if new. */
    public static Record of(UUID id, String name) {
        return CACHE.computeIfAbsent(id, k -> {
            Record r = new Record();
            r.uuid = k.toString();
            r.name = name;
            r.firstSeen = System.currentTimeMillis();
            return r;
        });
    }

    public static Record byName(String name) {
        for (Record r : CACHE.values()) if (r.name != null && r.name.equalsIgnoreCase(name)) return r;
        for (Record r : CACHE.values()) if (r.nickname != null && r.nickname.equalsIgnoreCase(name)) return r;
        return null;
    }

    public static Collection<Record> all() {
        return CACHE.values();
    }

    /** Update the name/nickname (renames the file when they change). */
    public static void names(UUID id, String name, String nick) {
        Record r = CACHE.get(id);
        if (r == null) return;
        String n = nick == null ? "" : nick;
        if (name.equals(r.name) && n.equals(r.nickname)) return;
        r.name = name;
        r.nickname = n;
        save(id);
    }

    public static void save(UUID id) {
        Record r = CACHE.get(id);
        if (r == null) return;
        String text = Json.GSON.toJson(r);
        Path target = dir().resolve(fileName(r));
        Path old = FILES.put(id, target);
        Io.file(() -> {
            if (old != null && !old.equals(target)) Json.delete(old);
            Json.write(target, text);
        });
    }

    public static void delete(UUID id) {
        CACHE.remove(id);
        Path old = FILES.remove(id);
        if (old != null) Io.file(() -> Json.delete(old));
    }

    static String fileName(Record r) {
        String base = safe(r.name == null ? r.uuid : r.name);
        String nick = r.nickname == null ? "" : safe(com.tac5studios.elementsshieldwall.util.Text.strip(r.nickname));
        if (!nick.isEmpty() && !nick.equalsIgnoreCase(base)) base = base + " (" + nick + ")";
        return base + ".json";
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9_ .-]", "").trim();
    }

    public static List<Record> search(String text) {
        String t = text.toLowerCase(Locale.ROOT);
        List<Record> out = new ArrayList<>();
        for (Record r : CACHE.values()) {
            if ((r.name != null && r.name.toLowerCase(Locale.ROOT).contains(t))
                    || (r.nickname != null && r.nickname.toLowerCase(Locale.ROOT).contains(t))) out.add(r);
        }
        return out;
    }
}
