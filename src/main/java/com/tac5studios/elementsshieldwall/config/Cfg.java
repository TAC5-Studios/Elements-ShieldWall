package com.tac5studios.elementsshieldwall.config;

import com.tac5studios.elementsshieldwall.check.Check;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Every config file, loaded together. Everything here reloads with /shieldwall reload. */
public final class Cfg {

    public static final TomlFile CHECKS = new TomlFile("checks.toml");
    public static final TomlFile JOIN = new TomlFile("joincheck.toml");
    public static final TomlFile CHANNELS = new TomlFile("channels.toml");
    public static final TomlFile ITEMS = new TomlFile("items.toml");
    public static final TomlFile MINING = new TomlFile("mining.toml");
    public static final TomlFile ESP = new TomlFile("anti_esp.toml");
    public static final TomlFile VPN = new TomlFile("vpn.toml");
    public static final TomlFile LOGIN = new TomlFile("login.toml");
    public static final TomlFile EXEMPT = new TomlFile("exempt_mods.toml");
    public static final TomlFile PERF = new TomlFile("perf.toml");
    public static final TomlFile LOGS = new TomlFile("logs.toml");
    public static final TomlFile PUNISH = new TomlFile("punish.toml");
    public static final TomlFile ALERTS = new TomlFile("alerts.toml");
    public static final TomlFile MESSAGES = new TomlFile("messages.toml");

    private static final List<TomlFile> ALL = List.of(CHECKS, JOIN, CHANNELS, ITEMS, MINING, ESP, VPN, LOGIN, EXEMPT,
            PERF, LOGS, PUNISH, ALERTS, MESSAGES);

    private static final Map<Check, CheckCfg> PER_CHECK = new EnumMap<>(Check.class);

    private Cfg() {}

    /** Returns the names of files that could not be read. */
    public static List<String> loadAll() {
        List<String> bad = new ArrayList<>();
        for (TomlFile f : ALL) if (!f.load()) bad.add(f.name());
        PER_CHECK.clear();
        for (Check c : Check.values()) PER_CHECK.put(c, new CheckCfg(c));
        return bad;
    }

    public static CheckCfg of(Check c) {
        CheckCfg cc = PER_CHECK.get(c);
        if (cc == null) {
            cc = new CheckCfg(c);
            PER_CHECK.put(c, cc);
        }
        return cc;
    }

    // ---------- [general] in checks.toml ----------

    public static double g(String key, double def) {
        return CHECKS.dbl("general." + key, def);
    }

    public static int gi(String key, int def) {
        return CHECKS.num("general." + key, def);
    }

    /** One check's settings from its [section] in checks.toml. */
    public static final class CheckCfg {
        public final Check check;
        public final boolean enabled;
        public final int level;
        public final int flags;
        public final int windowSeconds;
        public final boolean prevent;
        public final boolean allowActions;
        public final String action;
        public final String command;
        public final double decay;

        CheckCfg(Check c) {
            this.check = c;
            String s = c.id() + ".";
            TomlFile f = CHECKS;
            this.enabled = f.bool(s + "enabled", true);
            this.level = Math.max(1, Math.min(5, f.num(s + "level", c.level)));
            int defFlags = switch (level) {
                case 1 -> f.num("levels.l1_flags", 9);
                case 2 -> f.num("levels.l2_flags", 6);
                case 3 -> f.num("levels.l3_flags", 4);
                case 4 -> f.num("levels.l4_flags", 3);
                default -> 1;
            };
            if (c.rating == Check.Rating.MEDIUM && level < 5) defFlags += f.num("levels.medium_extra_flags", 2);
            this.flags = Math.max(1, f.num(s + "flags", defFlags));
            this.windowSeconds = Math.max(10, f.num(s + "window_seconds", f.num("levels.window_seconds", 300)));
            boolean weak = c.rating == Check.Rating.WEAK;
            this.allowActions = f.bool(s + "allow_actions", !weak);
            this.prevent = (!weak || allowActions) && f.bool(s + "prevent", c.rating == Check.Rating.STRONG);
            this.action = f.str(s + "action", "strike");
            this.command = f.str(s + "command", "");
            this.decay = f.dbl(s + "decay_per_second", f.dbl("levels.decay_per_second", 0.02));
        }

        public double num(String key, double def) {
            return CHECKS.dbl(check.id() + "." + key, def);
        }

        public int inum(String key, int def) {
            return CHECKS.num(check.id() + "." + key, def);
        }

        public boolean bool(String key, boolean def) {
            return CHECKS.bool(check.id() + "." + key, def);
        }
    }
}
