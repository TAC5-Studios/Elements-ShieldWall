package com.tac5studios.elementsshieldwall.config;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import net.neoforged.fml.ModList;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * features.toml - the master control file. Read once at server start (switches need a restart).
 * The overlap guard turns a feature off when another installed mod already does its job.
 */
public final class Features {

    public static final TomlFile FILE = new TomlFile("features.toml");

    private static final Map<String, Boolean> SWITCHES = new HashMap<>();
    /** Feature -> mod that switched it off. */
    private static final Map<String, String> GUARDED = new LinkedHashMap<>();

    private Features() {}

    public static void load() {
        FILE.load();
        SWITCHES.clear();
        for (String k : List.of("enabled", "mod_check", "client_brand", "sign_probe", "channel_lookup", "movement", "combat",
                "world", "packets", "channels", "items", "mining", "decoys", "anti_esp", "esp_aim", "economy", "macros",
                "combat_log", "alts", "vpn", "login_protection", "staff_guard", "account_watch", "item_audit", "evidence",
                "alerts", "discord", "ban_waves", "web_page")) {
            SWITCHES.put(k, FILE.bool(k, defaultOn(k)));
        }
        SWITCHES.put("enabled", FILE.bool("enabled", true));
        guard();
    }

    private static boolean defaultOn(String k) {
        return switch (k) {
            case "anti_esp", "discord", "ban_waves", "economy" -> false;
            default -> true;
        };
    }

    /** Re-run the overlap guard (also used by /shieldwall reload). Returns how many features it turned off. */
    public static int guard() {
        GUARDED.clear();
        Set<String> forceOn = Set.copyOf(FILE.strings("overlap_guard.force_on"));
        Map<String, java.util.ArrayList<String>> all = new LinkedHashMap<>();
        for (String e : FILE.strings("overlap_guard.mods")) {
            int i = e.indexOf('=');
            if (i <= 0) continue;
            all.computeIfAbsent(e.substring(0, i).trim(), k -> new java.util.ArrayList<>()).add(e.substring(i + 1).trim());
        }
        if (!FILE.bool("overlap_guard.enabled", true)) return 0;
        ModList ml = ModList.get();
        all.forEach((feature, mods) -> {
            if (forceOn.contains(feature)) return;
            for (String m : mods) {
                if (ml != null && ml.isLoaded(m)) {
                    GUARDED.put(feature, m);
                    ElementsShieldWall.LOGGER.info("[ShieldWall] '{}' is turned off because {} already does it. Add it to force_on to keep it.",
                            feature, m);
                    break;
                }
            }
        });
        return GUARDED.size();
    }

    public static boolean on(String feature) {
        if (!SWITCHES.getOrDefault("enabled", true)) return false;
        if ("enabled".equals(feature)) return true;
        if (GUARDED.containsKey(feature)) return false;
        return SWITCHES.getOrDefault(feature, defaultOn(feature));
    }

    public static Map<String, String> guarded() {
        return GUARDED;
    }
}
