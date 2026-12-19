package com.tac5studios.elementsshieldwall.join;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.config.Msg;
import com.tac5studios.elementsshieldwall.core.Alerts;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.core.Logs;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.data.PlayersDb;
import com.tac5studios.elementsshieldwall.perm.Perm;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.IpBanListEntry;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Login protection, before the player is in the world: login flood limit, VPN check, impersonation alerts,
 * and the staff login guard after join.
 */
public final class Login {

    private static MinecraftServer server;
    private static final Map<String, ArrayDeque<Long>> PER_IP = new ConcurrentHashMap<>();
    private static final ArrayDeque<Long> TOTAL = new ArrayDeque<>();
    private static final Map<String, ArrayDeque<Long>> IMPERSONATION = new ConcurrentHashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();
    /** VPN hits let in (alert action), flagged once the player is in. */
    private static final Map<String, String> VPN_SEEN = new ConcurrentHashMap<>();

    private Login() {}

    public static void server(MinecraftServer s) {
        server = s;
    }

    public static String ip(Connection c) {
        SocketAddress a = c.getRemoteAddress();
        if (a instanceof InetSocketAddress in && in.getAddress() != null) return in.getAddress().getHostAddress();
        return "";
    }

    // =====================================================================
    // hello (network thread)
    // =====================================================================

    /** Returns a refusal reason, or null to let the login go on. */
    public static Component onHello(Connection conn, String name) {
        if (server == null || !Features.on("enabled") || conn.isMemoryConnection()) return null;
        String ip = ip(conn);
        long now = System.currentTimeMillis();
        if (Features.on("login_protection")) {
            synchronized (TOTAL) {
                while (!TOTAL.isEmpty() && now - TOTAL.peekFirst() > 1000) TOTAL.pollFirst();
                if (TOTAL.size() >= Cfg.LOGIN.num("max_logins_total_per_second", 20)) {
                    return Msg.get("login.busy", "&cThe server is busy. Try again in a moment.");
                }
                TOTAL.addLast(now);
            }
            ArrayDeque<Long> q = PER_IP.computeIfAbsent(ip, k -> new ArrayDeque<>());
            synchronized (q) {
                while (!q.isEmpty() && now - q.peekFirst() > 60_000) q.pollFirst();
                if (q.size() >= Cfg.LOGIN.num("max_logins_per_minute", 5)) {
                    Logs.event("Login flood limit: " + name + " from " + ip);
                    return Msg.get("login.too_many", "&cToo many logins. Wait a minute.");
                }
                q.addLast(now);
            }
        }
        if (Features.on("vpn")) {
            Vpn.Hit hit = Vpn.match(ip);
            if (hit != null && Cfg.VPN.strings("vpn_allow").stream().noneMatch(n -> n.equalsIgnoreCase(name))) {
                String action = Cfg.VPN.str("action", "kick");
                boolean isNew = PlayersDb.byName(name) == null;
                boolean kick = "kick".equals(action) || "kick_new".equals(action) && isNew;
                String text = name + " joined through a " + hit.list() + " range (" + ip + " in " + hit.range() + ")" + (kick ? ": refused" : "");
                server.execute(() -> {
                    Logs.event("VPN: " + text);
                    Alerts.staffQuiet("&e" + text, null);
                });
                if (!kick) VPN_SEEN.put(name.toLowerCase(), hit.list() + " range " + hit.range());
                if (kick) return Msg.get("login.vpn", "&eWe detected a VPN or proxy. Please reconnect without it.");
            }
        }
        return null;
    }

    // =====================================================================
    // failed sign-in (impersonation)
    // =====================================================================

    public static void onLoginDisconnect(Connection conn, String name, Component reason) {
        if (server == null || name == null || !Features.on("login_protection")) return;
        if (!(reason.getContents() instanceof TranslatableContents tc) || !"multiplayer.disconnect.unverified_username".equals(tc.getKey())) return;
        String ip = ip(conn);
        server.execute(() -> impersonation(name, ip));
    }

    private static void impersonation(String name, String ip) {
        boolean staff = server.getPlayerList().getOps().get(new com.mojang.authlib.GameProfile(uuidOf(name), name)) != null || staffNames().contains(name.toLowerCase());
        long now = System.currentTimeMillis();
        ArrayDeque<Long> q = IMPERSONATION.computeIfAbsent(ip, k -> new ArrayDeque<>());
        while (!q.isEmpty() && now - q.peekFirst() > 3_600_000) q.pollFirst();
        q.addLast(now);
        int limit = staff ? Cfg.LOGIN.num("impersonation_ban_after", 1) : Cfg.LOGIN.num("impersonation_ban_after_player", 3);
        Logs.event("Failed sign-in as " + name + " from " + ip + (staff ? " (staff name)" : ""));
        Logs.punishment("Impersonation attempt: " + name + " from " + ip);
        if (staff || q.size() >= limit) Alerts.staff("&cSomeone tried to sign in as &f" + name + " &cfrom &f" + ip + " &7(failed sign-in)", null);
        if (q.size() >= limit) {
            var bans = server.getPlayerList().getIpBans();
            if (!bans.isBanned(ip)) {
                bans.add(new IpBanListEntry(ip, new Date(), "ShieldWall", null, "Tried to sign in as " + name));
                Logs.punishment("IP " + ip + " banned: tried to sign in as " + name);
            }
        }
    }

    private static UUID uuidOf(String name) {
        UUID u = PlayersDb.byName(name);
        return u == null ? new UUID(0, 0) : u;
    }

    private static Set<String> staffNames() {
        Set<String> s = new HashSet<>();
        for (String n : server.getPlayerList().getOpNames()) s.add(n.toLowerCase());
        for (var e : PlayersDb.all().values()) if (e.pinHash != null && !e.pinHash.isEmpty() && e.name != null) s.add(e.name.toLowerCase());
        return s;
    }

    // =====================================================================
    // staff login guard
    // =====================================================================

    public static boolean isStaff(ServerPlayer p) {
        return p.server.getPlayerList().isOp(p.getGameProfile()) || Perm.has(p, Perm.GUARD);
    }

    public static void onJoin(ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null) return;
        String ip = ip(p.connection.getConnection());
        PlayersDb.Entry e = PlayersDb.of(p.getUUID(), p.getGameProfile().getName());
        boolean newIp = !e.ips.containsKey(ip) && !e.ips.isEmpty();
        PlayersDb.seen(p.getUUID(), p.getGameProfile().getName(), ip);
        String vpn = VPN_SEEN.remove(p.getGameProfile().getName().toLowerCase());
        if (vpn != null) Flags.flag(d, Check.VPN, "joined through a " + vpn);
        if (!Features.on("staff_guard") || !isStaff(p)) return;
        Vpn.Hit hit = Vpn.match(ip);
        boolean trusted = e.trusted.containsKey(ip) && hit == null;
        if (trusted) {
            e.trusted.put(ip, System.currentTimeMillis());
            return;
        }
        if (e.pinHash == null || e.pinHash.isEmpty()) {
            if (newIp || hit != null) Alerts.staff("&e" + d.name + " &7(staff) joined from " + (hit != null ? "a hosting/VPN range" : "a new IP") + ". No guard PIN is set.", d.name);
            return;
        }
        d.guardLocked = true;
        d.extra.put("freezeAt", p.position());
        d.pinTries = 0;
        p.sendSystemMessage(Msg.get("guard.locked", "&6&lShieldWall &7» &eNew location. Verify with &f/shieldwall verify <pin>&e before you can play."));
        Alerts.staffQuiet("&e" + d.name + " &7(staff) joined from " + (hit != null ? "a hosting/VPN range" : "a new IP") + " and is locked until verified.", d.name);
    }

    public static boolean verify(ServerPlayer p, String pin) {
        PData d = PData.get(p);
        PlayersDb.Entry e = PlayersDb.get(p.getUUID());
        if (d == null || e == null || !d.guardLocked) return false;
        if (hash(pin, e.pinSalt).equals(e.pinHash)) {
            d.guardLocked = false;
            d.pinTries = 0;
            e.trusted.put(ip(p.connection.getConnection()), System.currentTimeMillis());
            PlayersDb.markDirty();
            Logs.event(d.name + " passed the staff login guard");
            return true;
        }
        d.pinTries++;
        if (d.pinTries >= 3) {
            Alerts.staff("&c" + d.name + " &7entered a wrong guard PIN 3 times from " + ip(p.connection.getConnection()) + ". Kicked.", d.name);
            Logs.punishment(d.name + " kicked: wrong guard PIN 3 times");
            p.connection.disconnect(Msg.get("guard.kicked", "&cWrong PIN."));
        }
        return false;
    }

    public static void setPin(UUID id, String name, String pin) {
        PlayersDb.Entry e = PlayersDb.of(id, name);
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        e.pinSalt = Base64.getEncoder().encodeToString(salt);
        e.pinHash = hash(pin, e.pinSalt);
        e.trusted.clear();
        PlayersDb.markDirty();
    }

    static String hash(String pin, String salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), Base64.getDecoder().decode(salt), 120_000, 256);
            return Base64.getEncoder().encodeToString(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded());
        } catch (Exception ex) {
            return "";
        }
    }

    /** Clear old login counters (once a minute). */
    public static void minute() {
        long now = System.currentTimeMillis();
        PER_IP.entrySet().removeIf(en -> {
            synchronized (en.getValue()) {
                return en.getValue().isEmpty() || now - en.getValue().peekLast() > 60_000;
            }
        });
        IMPERSONATION.entrySet().removeIf(en -> en.getValue().isEmpty() || now - en.getValue().peekLast() > 3_600_000);
    }
}
