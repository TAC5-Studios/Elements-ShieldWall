package com.tac5studios.elementsshieldwall.data;

import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.core.Io;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * players.db: IPs, client fingerprints, brands, known staff IPs and hashed PINs.
 * Player data, so IPs are dropped after retention_days.
 */
public final class PlayersDb {

    public static class Entry {
        public String name;
        public long firstSeen;
        public long lastSeen;
        public String lastIp = "";
        public Map<String, Long> ips = new LinkedHashMap<>();
        public String brand = "";
        /** Hash of the client's channels the server doesn't have (empty = pack only). */
        public String fingerprint = "";
        public List<String> extraChannels = new ArrayList<>();
        /** Staff login guard: trusted IP -> last verified. */
        public Map<String, Long> trusted = new LinkedHashMap<>();
        public String pinHash = "";
        public String pinSalt = "";
        public Set<String> countries = new LinkedHashSet<>();
        public boolean hostingSeen;
    }

    public static class Data {
        public Map<String, Entry> players = new LinkedHashMap<>();
    }

    private static final Map<UUID, Entry> PLAYERS = new ConcurrentHashMap<>();
    private static volatile boolean dirty;

    private PlayersDb() {}

    private static Path file() {
        return Json.dir().resolve("players.db");
    }

    public static void load() {
        PLAYERS.clear();
        Data d = Json.read(file(), Data.class);
        if (d == null || d.players == null) return;
        d.players.forEach((k, v) -> {
            try {
                PLAYERS.put(UUID.fromString(k), v);
            } catch (IllegalArgumentException ignored) {
            }
        });
        prune();
    }

    public static Entry get(UUID id) {
        return PLAYERS.get(id);
    }

    public static Entry of(UUID id, String name) {
        Entry e = PLAYERS.computeIfAbsent(id, k -> {
            Entry n = new Entry();
            n.firstSeen = System.currentTimeMillis();
            return n;
        });
        if (name != null) e.name = name;
        dirty = true;
        return e;
    }

    public static UUID byName(String name) {
        for (Map.Entry<UUID, Entry> e : PLAYERS.entrySet()) {
            if (e.getValue().name != null && e.getValue().name.equalsIgnoreCase(name)) return e.getKey();
        }
        return null;
    }

    public static Map<UUID, Entry> all() {
        return PLAYERS;
    }

    public static void seen(UUID id, String name, String ip) {
        Entry e = of(id, name);
        long now = System.currentTimeMillis();
        e.lastSeen = now;
        if (ip != null && !ip.isEmpty()) {
            e.lastIp = ip;
            e.ips.put(ip, now);
        }
        dirty = true;
    }

    /** Every other account seen on any of this player's IPs. */
    public static Set<UUID> sameIp(UUID id) {
        Set<UUID> out = new LinkedHashSet<>();
        Entry me = PLAYERS.get(id);
        if (me == null) return out;
        for (Map.Entry<UUID, Entry> e : PLAYERS.entrySet()) {
            if (e.getKey().equals(id)) continue;
            for (String ip : me.ips.keySet()) if (e.getValue().ips.containsKey(ip)) {
                out.add(e.getKey());
                break;
            }
        }
        return out;
    }

    public static Set<UUID> onIp(String ip) {
        Set<UUID> out = new LinkedHashSet<>();
        PLAYERS.forEach((k, v) -> {
            if (v.ips.containsKey(ip)) out.add(k);
        });
        return out;
    }

    public static Set<UUID> sameFingerprint(UUID id) {
        Set<UUID> out = new LinkedHashSet<>();
        Entry me = PLAYERS.get(id);
        if (me == null || me.fingerprint.isEmpty()) return out;
        PLAYERS.forEach((k, v) -> {
            if (!k.equals(id) && me.fingerprint.equals(v.fingerprint)) out.add(k);
        });
        return out;
    }

    public static void markDirty() {
        dirty = true;
    }

    /** Drop IPs and trusted IPs older than retention_days. */
    public static void prune() {
        long cut = System.currentTimeMillis() - Cfg.LOGS.num("retention_days", 30) * 86_400_000L;
        long trustCut = System.currentTimeMillis() - Cfg.LOGIN.num("guard.trust_days", 30) * 86_400_000L;
        for (Entry e : PLAYERS.values()) {
            e.ips.values().removeIf(t -> t < cut);
            e.trusted.values().removeIf(t -> t < trustCut);
            if (e.ips.isEmpty()) e.lastIp = "";
        }
        dirty = true;
    }

    public static void saveIfDirty() {
        if (!dirty) return;
        dirty = false;
        Data d = new Data();
        PLAYERS.forEach((k, v) -> d.players.put(k.toString(), v));
        String text = Json.GSON.toJson(d);
        Io.file(() -> Json.write(file(), text));
    }
}
