package com.tac5studios.elementsshieldwall.core;

import com.mojang.authlib.GameProfile;
import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.config.Msg;
import com.tac5studios.elementsshieldwall.data.Json;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.data.Record;
import com.tac5studios.elementsshieldwall.data.Records;
import com.tac5studios.elementsshieldwall.perm.Perm;
import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.UserBanList;
import net.minecraft.server.players.UserBanListEntry;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Strikes, the ban ladder and level 5 jail.
 * Levels 1-4: verbal warning, written warning, then kick / temp ban. Level 5: jail and admin review.
 */
@SuppressWarnings("resource") // Level is only read, never owned
public final class Punish {

    /** kick, 1 hour, 1 day, 7 days, 30 days. */
    public static final long[] LADDER = {0, 3_600_000L, 86_400_000L, 7 * 86_400_000L, 30 * 86_400_000L};
    private static final String[] LADDER_NAME = {"kick", "ban 1h", "ban 1d", "ban 7d", "ban 30d"};

    private static MinecraftServer server;
    private static final List<Runnable> HELD = new ArrayList<>();

    public static class Wave {
        public List<String[]> queue = new ArrayList<>(); // {uuid, name, check, step}
    }

    private static Wave wave = new Wave();

    private Punish() {}

    public static void server(MinecraftServer s) {
        server = s;
        Wave w = Json.read(waveFile(), Wave.class);
        wave = w == null || w.queue == null ? new Wave() : w;
    }

    private static Path waveFile() {
        return Json.dir().resolve("banwave.json");
    }

    // =====================================================================
    // strikes
    // =====================================================================

    public static void strike(UUID id, String name, Check c, String detail, String evidence) {
        Cfg.CheckCfg cc = Cfg.of(c);
        int level = cc.level;
        if (level >= 5) {
            jail(id, name, c, detail, evidence);
            return;
        }
        Record r = Records.of(id, name);
        Record.Level lv = r.level(level);
        long now = System.currentTimeMillis();
        if (lv.strikes > 0 && now - lv.lastStrike > expiryMs(level)) lv.strikes = 0;
        lv.strikes++;
        lv.lastStrike = now;
        Record.Infraction inf = new Record.Infraction();
        inf.time = now;
        inf.check = c.id();
        inf.level = level;
        inf.strike = lv.strikes;
        inf.detail = detail;
        inf.evidence = evidence == null ? "" : evidence;
        ServerPlayer p = server == null ? null : server.getPlayerList().getPlayer(id);
        switch (lv.strikes) {
            case 1 -> {
                inf.action = "verbal warning";
                if (p != null) p.sendSystemMessage(Msg.get("punish.verbal", "&e&lShieldWall &7» &eYou were flagged. This is a verbal warning."));
            }
            case 2 -> {
                inf.action = "written warning";
                if (p != null) p.sendSystemMessage(Msg.get("punish.written", "&6&lShieldWall &7» &6You were flagged again. A written warning is now on your record."));
            }
            default -> {
                lv.strikes = 0;
                if (r.lastMaxBan > 0) {
                    inf.action = "repeat offender";
                    r.history.add(inf);
                    Records.save(id);
                    jail(id, name, Check.REPEAT_OFFENDER, "strike 3 after a 30 day ban (" + c.id() + ": " + detail + ")", evidence);
                    return;
                }
                int step = lv.ladder < 0 ? Math.min(level - 1, 3) : Math.min(lv.ladder + 1, LADDER.length - 1);
                lv.ladder = step;
                if (step == LADDER.length - 1) r.lastMaxBan = now;
                inf.action = LADDER_NAME[step];
                if (Features.on("ban_waves") && "ban_wave".equals(cc.action)) {
                    inf.action += " (ban wave)";
                    wave.queue.add(new String[]{id.toString(), name, c.id(), String.valueOf(step)});
                    saveWave();
                } else {
                    hold(() -> ladder(id, name, step, c.id()));
                }
            }
        }
        r.history.add(inf);
        Records.save(id);
        String text = name + " " + c.id() + " L" + level + " strike " + inf.strike + ": " + inf.action + " (" + detail + ")";
        Logs.punishment(text);
        Logs.session("STRIKE " + text);
        Alerts.staff("&f" + name + " &7got &c" + inf.action + " &7(L" + level + ", " + c.display() + ")", name);
    }

    private static long expiryMs(int level) {
        int days = switch (level) {
            case 1 -> Cfg.PUNISH.num("expiry.l1_days", 2);
            case 2 -> Cfg.PUNISH.num("expiry.l2_days", 5);
            case 3 -> Cfg.PUNISH.num("expiry.l3_days", 15);
            default -> Cfg.PUNISH.num("expiry.l4_days", 30);
        };
        return days * 86_400_000L;
    }

    /** Kick or temp ban for a ladder step. */
    static void ladder(UUID id, String name, int step, String check) {
        if (server == null) return;
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        String custom = Cfg.PUNISH.str(step == 0 ? "commands.kick" : "commands.ban", "").trim();
        if (!custom.isEmpty()) {
            command(custom.replace("{duration}", step == 0 ? "" : Text.duration(LADDER[step])).replace("{minutes}", String.valueOf(LADDER[step] / 60000)), name);
            return;
        }
        if (step == 0) {
            if (p != null) p.connection.disconnect(Msg.get("punish.kick", "&cYou were flagged by ShieldWall and removed from the server."));
            return;
        }
        long ms = LADDER[step];
        ban(id, name, new Date(System.currentTimeMillis() + ms), Msg.raw("punish.ban_reason", "Flagged by ShieldWall ({duration})", "duration", Text.duration(ms)));
        if (p != null) p.connection.disconnect(Msg.get("punish.ban", "&cYou were flagged by ShieldWall and banned for {duration}.", "duration", Text.duration(ms)));
    }

    /** Vanilla ban list: works with any ban mod (Elements: Nexus uses the same list). expires = null: permanent. */
    static void ban(UUID id, String name, Date expires, String reason) {
        UserBanList bans = server.getPlayerList().getBans();
        GameProfile gp = new GameProfile(id, name);
        bans.add(new UserBanListEntry(gp, new Date(), "ShieldWall", expires, reason));
    }

    public static void command(String cmd, String player) {
        if (cmd == null || cmd.isBlank() || server == null) return;
        String c = cmd.replace("{player}", player);
        if (c.startsWith("/")) c = c.substring(1);
        String run = c;
        hold(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), run));
    }

    /** Kicks, bans and commands wait while the server lags. */
    private static void hold(Runnable r) {
        if (Lag.paused()) {
            synchronized (HELD) {
                HELD.add(r);
            }
        } else {
            r.run();
        }
    }

    static void runHeld() {
        List<Runnable> list;
        synchronized (HELD) {
            list = new ArrayList<>(HELD);
            HELD.clear();
        }
        list.forEach(Runnable::run);
    }

    // =====================================================================
    // level 5: jail and review
    // =====================================================================

    public static void jail(UUID id, String name, Check c, String detail, String evidence) {
        Record r = Records.of(id, name);
        if (r.jail == null) {
            r.jail = new Record.Jail();
            r.jail.since = System.currentTimeMillis();
            r.jail.check = c.id();
            r.jail.detail = detail;
            r.jail.evidence = evidence == null ? "" : evidence;
            Record.Infraction inf = new Record.Infraction();
            inf.time = r.jail.since;
            inf.check = c.id();
            inf.level = 5;
            inf.action = "jail (waiting for review)";
            inf.detail = detail;
            inf.evidence = r.jail.evidence;
            r.history.add(inf);
            Logs.punishment(name + " " + c.id() + " L5: jail (" + detail + ")");
            Logs.session("JAIL " + name + " " + c.id() + " " + detail);
            Alerts.staff("&4&l" + name + " &cwas jailed (L5, " + c.display() + "). &7Review: &f/shieldwall case " + name, name);
        }
        Records.save(id);
        ServerPlayer p = server == null ? null : server.getPlayerList().getPlayer(id);
        if (p != null) applyJail(p, r);
    }

    /** Put an online player in jail (Nexus jail when it has a jail spot, otherwise our own). */
    public static void applyJail(ServerPlayer p, Record r) {
        PData d = PData.get(p);
        if (d != null) d.jailed = true;
        if (!r.jail.applied || r.jail.nexus) {
            r.jail.nexus = nexusJail(p);
            r.jail.applied = true;
            Records.save(p.getUUID());
        }
        if (d != null && !r.jail.nexus) {
            d.frozen = true;
            d.extra.put("freezeAt", p.position());
        }
        p.sendSystemMessage(Msg.get("punish.jail", "&c&lShieldWall &7» &cYou were flagged and are held for staff review. Only admins can see your chat."));
    }

    private static boolean nexusJail(ServerPlayer p) {
        if (!net.neoforged.fml.ModList.get().isLoaded("elements_nexus") || !Cfg.PUNISH.bool("use_nexus_jail", true)) return false;
        try {
            Class<?> m = Class.forName("com.tac5studios.elementsnexus.moderation.Moderation");
            Method jail = m.getMethod("jail", ServerPlayer.class, long.class, String.class, String.class);
            Object ok = jail.invoke(null, p, 0L, "Held for ShieldWall review", "ShieldWall");
            return ok instanceof Boolean b && b;
        } catch (Throwable t) {
            ElementsShieldWall.LOGGER.debug("[ShieldWall] Nexus jail not used: {}", t.toString());
            return false;
        }
    }

    private static void nexusRelease(ServerPlayer p) {
        try {
            Class<?> m = Class.forName("com.tac5studios.elementsnexus.moderation.Moderation");
            m.getMethod("release", ServerPlayer.class).invoke(null, p);
        } catch (Throwable ignored) {
        }
    }

    /** Admin review: false alarm. Release and clear the case. */
    public static boolean release(Record r, String by) {
        if (r.jail == null) return false;
        UUID id = UUID.fromString(r.uuid);
        boolean nexus = r.jail.nexus;
        for (Record.Infraction i : r.history) if (i.level == 5 && !i.pardoned && i.time >= r.jail.since) i.pardoned = true;
        r.jail = null;
        Records.save(id);
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p != null) {
            PData d = PData.get(p);
            if (d != null) {
                d.jailed = false;
                d.frozen = false;
            }
            if (nexus) nexusRelease(p);
            p.sendSystemMessage(Msg.get("punish.released", "&a&lShieldWall &7» &aStaff reviewed your case. You are free to go."));
        }
        Logs.punishment(r.name + " released from review by " + by);
        Alerts.staffQuiet("&a" + r.name + " &7was released by " + by + ".", r.name);
        return true;
    }

    /** Admin review: genuine. Permanent ban (only level 5 can end here). */
    public static boolean permBan(Record r, String by) {
        if (r.jail == null) return false;
        UUID id = UUID.fromString(r.uuid);
        r.permBanned = true;
        Record.Infraction inf = new Record.Infraction();
        inf.time = System.currentTimeMillis();
        inf.check = r.jail.check;
        inf.level = 5;
        inf.action = "permanent ban";
        inf.by = by;
        inf.detail = "confirmed by review";
        r.history.add(inf);
        boolean nexus = r.jail.nexus;
        r.jail = null;
        Records.save(id);
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p != null && nexus) nexusRelease(p);
        ban(id, r.name, null, Msg.raw("punish.perm_reason", "Banned by ShieldWall after review"));
        if (p != null) p.connection.disconnect(Msg.get("punish.perm", "&cYou were banned after a staff review."));
        Logs.punishment(r.name + " permanently banned by " + by);
        Alerts.staffQuiet("&4" + r.name + " &7was permanently banned by " + by + ".", r.name);
        return true;
    }

    /** Pardon: clear strikes (one level or all) and mark infractions pardoned. */
    public static void pardon(Record r, int level, String by) {
        for (var e : r.levels.entrySet()) {
            if (level > 0 && !e.getKey().equals(String.valueOf(level))) continue;
            e.getValue().strikes = 0;
        }
        for (Record.Infraction i : r.history) if (level <= 0 || i.level == level) i.pardoned = true;
        Records.save(UUID.fromString(r.uuid));
        Logs.punishment(r.name + " pardoned" + (level > 0 ? " (L" + level + ")" : "") + " by " + by);
    }

    /** Clear everything: strikes, ladder steps, history. */
    public static void clear(Record r, String by) {
        r.levels.clear();
        r.history.clear();
        r.lastMaxBan = 0;
        Records.save(UUID.fromString(r.uuid));
        Logs.punishment(r.name + " record cleared by " + by);
    }

    // =====================================================================
    // ban waves
    // =====================================================================

    public static List<String[]> waveQueue() {
        return wave.queue;
    }

    public static int runWave(String by) {
        List<String[]> q = new ArrayList<>(wave.queue);
        wave.queue.clear();
        saveWave();
        for (String[] e : q) {
            try {
                ladder(UUID.fromString(e[0]), e[1], Integer.parseInt(e[3]), e[2]);
            } catch (RuntimeException ignored) {
            }
        }
        Logs.punishment("Ban wave run by " + by + ": " + q.size() + " players");
        return q.size();
    }

    public static void clearWave() {
        wave.queue.clear();
        saveWave();
    }

    private static void saveWave() {
        String text = Json.GSON.toJson(wave);
        Io.file(() -> Json.write(waveFile(), text));
    }

    /** Ban wave timer from punish.toml (minutes, 0 = off). Called once a minute. */
    private static long lastWave = System.currentTimeMillis();

    public static void minute() {
        int every = Cfg.PUNISH.num("ban_wave_minutes", 0);
        if (every <= 0 || wave.queue.isEmpty() || Lag.paused()) return;
        if (System.currentTimeMillis() - lastWave >= every * 60_000L) {
            lastWave = System.currentTimeMillis();
            runWave("timer");
        }
    }

    /** May this player send chat while jailed? Only to admins. */
    public static boolean isAdmin(ServerPlayer p) {
        return Perm.isAdmin(p);
    }

    /** Every second: remind a guard-locked player how to verify (every 10 seconds). */
    public static void guardReminder(PData d) {
        if (!d.guardLocked || d.player == null || d.ticks % 200 >= 20) return;
        d.player.sendSystemMessage(Msg.get("guard.locked", "&6&lShieldWall &7» &eNew location. Verify with &f/shieldwall verify <pin>&e before you can play."));
    }

    // =====================================================================
    // staff spectate
    // =====================================================================

    public static void startSpectate(ServerPlayer staff, ServerPlayer target) {
        PData d = PData.get(staff);
        if (d == null) return;
        if (d.spectating == null) {
            d.spectateBack = staff.position();
            d.spectateMode = staff.gameMode.getGameModeForPlayer();
            d.spectateDim = staff.level().dimension();
        }
        d.spectating = target.getUUID();
        staff.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
        staff.teleportTo(target.serverLevel(), target.getX(), target.getY(), target.getZ(), target.getYRot(), target.getXRot());
        staff.setCamera(target);
    }

    public static void endSpectate(PData d) {
        ServerPlayer staff = d.player;
        if (staff == null || d.spectating == null) return;
        d.spectating = null;
        staff.setCamera(staff);
        var level = server.getLevel(d.spectateDim);
        if (level != null && d.spectateBack != null) {
            staff.teleportTo(level, d.spectateBack.x, d.spectateBack.y, d.spectateBack.z, staff.getYRot(), staff.getXRot());
        }
        if (d.spectateMode != null) staff.setGameMode(d.spectateMode);
    }
}
