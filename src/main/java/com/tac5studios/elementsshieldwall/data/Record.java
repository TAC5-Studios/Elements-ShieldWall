package com.tac5studios.elementsshieldwall.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One player's record: strikes per level, the ban ladder, every infraction, jail state. */
public class Record {

    public String uuid;
    public String name;
    public String nickname = "";
    public long firstSeen;
    /** "1".."4" -> state for that level. Levels never stack. */
    public Map<String, Level> levels = new LinkedHashMap<>();
    public List<Infraction> history = new ArrayList<>();
    /** Level 5 case, waiting for admin review. */
    public Jail jail;
    public boolean permBanned;
    /** Last temp ban ended at 30 days (for the level 5 repeat offender rule). */
    public long lastMaxBan;

    public static class Level {
        public int strikes;
        public long lastStrike;
        /** Next ban ladder step for this level (-1 = not started). */
        public int ladder = -1;
    }

    public static class Infraction {
        public long time;
        public String check;
        public int level;
        /** 1-3 for levels 1-4, 0 for level 5. */
        public int strike;
        /** verbal, written, kick, ban 1h, jail, ... */
        public String action;
        public String detail;
        public String by = "ShieldWall";
        public boolean pardoned;
        public String evidence = "";
    }

    public static class Jail {
        public long since;
        public String check;
        public String detail;
        public String evidence = "";
        /** True once the player has been put in jail (false = waiting for them to log in). */
        public boolean applied;
        /** True if Nexus holds the jail. */
        public boolean nexus;
    }

    public Level level(int l) {
        return levels.computeIfAbsent(String.valueOf(l), k -> new Level());
    }
}
