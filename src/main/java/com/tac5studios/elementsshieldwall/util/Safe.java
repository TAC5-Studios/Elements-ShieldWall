package com.tac5studios.elementsshieldwall.util;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A check must never crash the server or drop a player: every hook runs through here. */
public final class Safe {

    private static final Map<String, Long> LAST = new ConcurrentHashMap<>();

    private Safe() {}

    public static void run(String where, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            log(where, t);
        }
    }

    public static void log(String where, Throwable t) {
        long now = System.currentTimeMillis();
        Long last = LAST.get(where);
        if (last != null && now - last < 60_000) return;
        LAST.put(where, now);
        ElementsShieldWall.LOGGER.error("[ShieldWall] Error in {} (the check was skipped)", where, t);
    }
}
