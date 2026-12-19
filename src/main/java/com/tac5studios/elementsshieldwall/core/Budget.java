package com.tac5studios.elementsshieldwall.core;

import com.tac5studios.elementsshieldwall.config.Cfg;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resource budget: the shared ray-test cap per tick, the mod's own time per tick, and shedding of the
 * expensive extras when the mod goes over tick_budget_ms for 5 seconds.
 */
public final class Budget {

    private static int rays;
    private static int raysUsedLastTick;
    private static long spentThisTick;
    private static final long[] SPENT = new long[100];
    private static int head;
    private static int overTicks;
    private static boolean shedding;
    private static final Map<String, long[]> PER = new LinkedHashMap<>(); // name -> {total ns, calls, peak ns}

    private Budget() {}

    /** Take one ray test from this tick's budget. */
    public static boolean ray() {
        if (rays >= Cfg.PERF.num("max_raycasts_per_tick", 200)) return false;
        rays++;
        return true;
    }

    /** Ray budget for low-priority extras (anti-ESP): at most half of the tick's rays. */
    public static boolean rayLow() {
        if (rays >= Cfg.PERF.num("max_raycasts_per_tick", 200) / 2) return false;
        rays++;
        return true;
    }

    /** Record a part of a measured section (profile only, not added to the tick total twice). */
    public static void part(String name, long start) {
        long t = System.nanoTime() - start;
        synchronized (PER) {
            long[] a = PER.computeIfAbsent(name, k -> new long[3]);
            a[0] += t;
            a[1]++;
            a[2] = Math.max(a[2], t);
        }
    }

    public static void tickStart() {
        raysUsedLastTick = rays;
        rays = 0;
        SPENT[head] = spentThisTick;
        head = (head + 1) % SPENT.length;
        double budgetNs = Cfg.PERF.dbl("tick_budget_ms", 2.0) * 1_000_000;
        if (spentThisTick > budgetNs) overTicks++;
        else overTicks = Math.max(0, overTicks - 1);
        boolean shed = overTicks > 100;
        if (shed && !shedding) {
            Alerts.staffQuiet("&eShieldWall is over its time budget. Pausing: " + String.join(", ", shedOrder()), null);
            Logs.event("Over the tick budget: shedding " + shedOrder());
        }
        if (!shed && shedding && overTicks == 0) Logs.event("Back under the tick budget");
        if (shed) shedding = true;
        else if (overTicks == 0) shedding = false;
        spentThisTick = 0;
    }

    public static List<String> shedOrder() {
        List<String> l = Cfg.PERF.strings("shed_order");
        return l.isEmpty() ? List.of("esp_aim", "unseen_container", "anti_esp", "decoys", "weak") : l;
    }

    /** Is this extra paused by the self-throttle? */
    public static boolean shed(String what) {
        return shedding && shedOrder().contains(what);
    }

    public static long start() {
        return System.nanoTime();
    }

    public static void end(String name, long start) {
        long t = System.nanoTime() - start;
        spentThisTick += t;
        synchronized (PER) {
            long[] a = PER.computeIfAbsent(name, k -> new long[3]);
            a[0] += t;
            a[1]++;
            a[2] = Math.max(a[2], t);
        }
    }

    public static Map<String, long[]> perCheck() {
        synchronized (PER) {
            Map<String, long[]> copy = new LinkedHashMap<>();
            PER.forEach((k, v) -> copy.put(k, v.clone()));
            return copy;
        }
    }

    /** Called once a minute: the profile shows the last minute only. */
    public static void resetProfile() {
        synchronized (PER) {
            PER.clear();
        }
    }

    public static double avgMs() {
        long s = 0;
        for (long v : SPENT) s += v;
        return s / (double) SPENT.length / 1_000_000.0;
    }

    public static double peakMs() {
        long m = 0;
        for (long v : SPENT) m = Math.max(m, v);
        return m / 1_000_000.0;
    }

    public static int raysLastTick() {
        return raysUsedLastTick;
    }

    public static boolean shedding() {
        return shedding;
    }
}
