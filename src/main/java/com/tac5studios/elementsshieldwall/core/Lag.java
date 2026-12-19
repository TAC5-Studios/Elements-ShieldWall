package com.tac5studios.elementsshieldwall.core;

import com.tac5studios.elementsshieldwall.config.Cfg;

/**
 * Server lag: average tick time over the last 5 seconds. Above lag_pause_mspt, kicks, bans and ban wave
 * entries are held; they run once the server is back under the limit for lag_resume_seconds.
 */
public final class Lag {

    private static final long[] TICKS = new long[100];
    private static int head, size;
    private static long last;
    private static boolean paused;
    private static long okSince;
    private static double mspt;
    private static int ticks;

    private Lag() {}

    public static void tick() {
        long now = System.nanoTime();
        if (last != 0) {
            TICKS[head] = now - last;
            head = (head + 1) % TICKS.length;
            if (size < TICKS.length) size++;
        }
        last = now;
        if (++ticks < 600) return; // the first 30 seconds after start are always slow
        long sum = 0;
        for (int i = 0; i < size; i++) sum += TICKS[i];
        // time between tick starts includes the 50 ms wait; mspt here is "how late we are" against 50 ms
        mspt = size == 0 ? 50 : sum / (double) size / 1_000_000.0;
        double limit = Cfg.g("lag_pause_mspt", 75);
        if (mspt > limit) {
            if (!paused) Logs.event("Server lag (" + Math.round(mspt) + " ms per tick): kicks and bans are held");
            paused = true;
            okSince = 0;
        } else if (paused) {
            if (okSince == 0) okSince = System.currentTimeMillis();
            if (System.currentTimeMillis() - okSince > Cfg.gi("lag_resume_seconds", 10) * 1000L) {
                paused = false;
                Logs.event("Server lag over: held actions run now");
                Punish.runHeld();
            }
        }
    }

    public static boolean paused() {
        return paused;
    }

    public static double mspt() {
        return mspt;
    }

    /** True while the last tick ran far over 50 ms (movement timers skip it). */
    public static boolean spike() {
        int i = Math.floorMod(head - 1, TICKS.length);
        return size > 0 && TICKS[i] > 100_000_000L;
    }
}
