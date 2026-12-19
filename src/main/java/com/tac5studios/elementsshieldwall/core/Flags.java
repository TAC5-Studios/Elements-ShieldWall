package com.tac5studios.elementsshieldwall.core;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.perm.Perm;

import java.util.ArrayDeque;

/**
 * The one place a check reports to. Adds to the violation level, logs, alerts, saves evidence,
 * and turns enough flags inside the window into a strike.
 */
public final class Flags {

    private Flags() {}

    /** Is this check running for this player right now (feature on, not exempt, not bypassed)? */
    public static boolean active(PData d, Check c) {
        if (d == null || d.player == null) return false;
        if (!Features.on(c.feature) || !Cfg.of(c).enabled) return false;
        // Held for review: movement, combat and building in the jail mean nothing more (packet checks keep running).
        if (d.jailed && ("movement".equals(c.feature) || "combat".equals(c.feature) || "world".equals(c.feature))) return false;
        return !exempt(d, c);
    }

    public static boolean exempt(PData d, Check c) {
        long now = System.currentTimeMillis();
        if (d.exemptAllUntil > now || d.exemptUntil[c.ordinal()] > now) return true;
        refreshBypass(d);
        return d.bypassAll || d.bypass[c.ordinal()];
    }

    private static void refreshBypass(PData d) {
        long now = System.currentTimeMillis();
        if (now - d.bypassAt < 5000 || d.player == null) return;
        d.bypassAt = now;
        d.bypassAll = Perm.has(d.player, Perm.BYPASS);
        for (Check c : Check.values()) d.bypass[c.ordinal()] = !d.bypassAll && Perm.has(d.player, Perm.bypass(c));
    }

    /**
     * Report a failed check. Returns true when the check should prevent the action
     * (its prevent setting is on and the player isn't exempt or in learning mode).
     */
    public static boolean flag(PData d, Check c, String detail) {
        return flag(d, c, detail, 0);
    }

    /** amount: how far over the limit, for learning mode. */
    public static boolean flag(PData d, Check c, String detail, double amount) {
        if (!active(d, c)) return false;
        if (Learn.on()) {
            Learn.record(d, c, amount, detail);
            return false;
        }
        Cfg.CheckCfg cc = Cfg.of(c);
        long now = System.currentTimeMillis();
        d.vl[c.ordinal()] += 1;
        d.lastFlag = now;
        ArrayDeque<Long> q = d.flags.computeIfAbsent(c, k -> new ArrayDeque<>());
        long cut = now - cc.windowSeconds * 1000L;
        while (!q.isEmpty() && q.peekFirst() < cut) q.pollFirst();
        q.addLast(now);
        int count = q.size();
        int ping = Logs.ping(d);
        boolean lag = Lag.paused();
        Logs.flag(d, c.id(), cc.level, detail, ping, lag);
        String ev = "";
        if (now - lastEvidence(d, c) > 5000) {
            ev = Logs.evidence(d, c.id(), detail);
            d.extra.put("ev_" + c.ordinal(), now);
            d.extra.put("evf_" + c.ordinal(), ev);
        } else {
            Object o = d.extra.get("evf_" + c.ordinal());
            if (o instanceof String s) ev = s;
        }
        Alerts.flag(d, c.id(), cc.level, count, detail, ping, lag);
        boolean acts = cc.allowActions && !"alert".equals(cc.action);
        if (acts && count >= cc.flags) {
            q.clear();
            if ("command".equals(cc.action)) {
                Punish.command(cc.command, d.name);
            } else {
                Punish.strike(d.id, d.name, c, detail, ev);
            }
        }
        return cc.prevent;
    }

    private static long lastEvidence(PData d, Check c) {
        return d.extra.get("ev_" + c.ordinal()) instanceof Long l ? l : 0L;
    }

    /** Violation levels fade every second. */
    public static void decay(PData d) {
        for (Check c : Check.values()) {
            int i = c.ordinal();
            if (d.vl[i] > 0) d.vl[i] = Math.max(0, d.vl[i] - Cfg.of(c).decay);
        }
    }

    public static void exempt(PData d, Check c, int ticks, String by) {
        long until = System.currentTimeMillis() + ticks * 50L;
        if (c == null) d.exemptAllUntil = Math.max(d.exemptAllUntil, until);
        else d.exemptUntil[c.ordinal()] = Math.max(d.exemptUntil[c.ordinal()], until);
        d.exemptBy = by;
        if (ticks >= 100) Logs.event("Exempt " + d.name + " from " + (c == null ? "all checks" : c.id()) + " for " + ticks + " ticks by " + by);
    }
}
