package com.tac5studios.elementsshieldwall.checks;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.config.Msg;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.core.Lag;
import com.tac5studios.elementsshieldwall.core.Punish;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;

/** Playtime macros and combat logging. */
public final class Behaviour {

    private Behaviour() {}

    // =====================================================================
    // macros: movement and look repeating exactly in a loop
    // =====================================================================

    /** Once a second. */
    public static void macroSample(PData d) {
        ServerPlayer p = d.player;
        if (p == null || !Features.on("macros")) return;
        PData.Move m = d.move;
        long h = 17;
        h = h * 31 + Math.round(p.getX() * 2);
        h = h * 31 + Math.round(p.getY() * 2);
        h = h * 31 + Math.round(p.getZ() * 2);
        h = h * 31 + Math.round(Mth.wrapDegrees(p.getYRot()));
        h = h * 31 + Math.round(p.getXRot());
        m.macroSamples[m.macroHead] = h;
        m.macroHead = (m.macroHead + 1) % m.macroSamples.length;
        if (m.macroSize < m.macroSamples.length) m.macroSize++;
        m.macroSince++;
        if (m.macroSince < 60) return;
        m.macroSince = 0;
        int need = Math.min(m.macroSamples.length, Cfg.CHECKS.num("macro.macro_minutes", 20) * 60);
        if (m.macroSize < need || !Flags.active(d, Check.MACRO)) return;
        // standing still is the playtime mod's own AFK job
        java.util.Set<Long> distinct = new java.util.HashSet<>();
        for (int i = 0; i < need; i++) distinct.add(m.macroSamples[Math.floorMod(m.macroHead - 1 - i, m.macroSamples.length)]);
        if (distinct.size() < 3) return;
        for (int period = 2; period <= 120; period++) {
            int match = 0, total = 0;
            for (int i = 0; i + period < need; i++) {
                long a = m.macroSamples[Math.floorMod(m.macroHead - 1 - i, m.macroSamples.length)];
                long b = m.macroSamples[Math.floorMod(m.macroHead - 1 - i - period, m.macroSamples.length)];
                total++;
                if (a == b) match++;
            }
            if (total > 0 && match >= total * 0.95) {
                m.macroSize = 0;
                Flags.flag(d, Check.MACRO, "the same " + period + " second loop of moves for " + need / 60 + " minutes");
                String cmd = Cfg.CHECKS.str("macro.command", "");
                if (!cmd.isBlank()) Punish.command(cmd, d.name);
                return;
            }
        }
    }

    // =====================================================================
    // combat logging
    // =====================================================================

    public static void tag(ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null || !Features.on("combat_log")) return;
        boolean was = d.combatTagUntil > System.currentTimeMillis();
        d.combatTagUntil = System.currentTimeMillis() + Cfg.CHECKS.num("combat_log.combat_tag_seconds", 15) * 1000L;
        if (!was) message(p, Msg.raw("combat.tagged", "&cIn combat. Don't log out for {seconds}s.", "seconds", Cfg.CHECKS.num("combat_log.combat_tag_seconds", 15)));
    }

    /** Every second: tell the player when the tag ends. */
    public static void second(PData d) {
        if (d.combatTagUntil == 0 || d.player == null) return;
        if (System.currentTimeMillis() > d.combatTagUntil) {
            d.combatTagUntil = 0;
            message(d.player, Msg.raw("combat.untagged", "&aYou are out of combat."));
        }
    }

    private static void message(ServerPlayer p, String text) {
        String where = Cfg.CHECKS.str("combat_log.message", "actionbar");
        if ("off".equals(where)) return;
        if ("chat".equals(where)) p.sendSystemMessage(Text.color(text));
        else p.connection.send(new ClientboundSetActionBarTextPacket(Text.color(text)));
    }

    /** The disconnect reason, recorded before the player is removed. */
    public static void onDisconnectReason(ServerPlayer p, Component reason) {
        PData d = PData.get(p);
        if (d == null) return;
        String key = reason.getContents() instanceof TranslatableContents tc ? tc.getKey() : reason.getString();
        d.extra.put("quitReason", key);
    }

    /** Leaving while tagged: only a clean quit counts (not kicks, timeouts, resets or server stops). */
    public static void onLeave(PData d) {
        ServerPlayer p = d.player;
        if (p == null || d.combatTagUntil < System.currentTimeMillis() || !Flags.active(d, Check.COMBAT_LOG)) return;
        Object r = d.extra.get("quitReason");
        if (!"disconnect.endOfStream".equals(r) && !"multiplayer.disconnect.generic".equals(r) && !"multiplayer.status.quitting".equals(r)) return;
        if (Lag.paused()) return;
        Flags.flag(d, Check.COMBAT_LOG, "logged out " + (d.combatTagUntil - System.currentTimeMillis()) / 1000 + "s before their combat tag ended");
        String action = Cfg.CHECKS.str("combat_log.on_logout", "alert");
        if ("kill".equals(action)) p.kill();
        else if ("command".equals(action)) Punish.command(Cfg.CHECKS.str("combat_log.command", ""), d.name);
    }
}
