package com.tac5studios.elementsshieldwall.check;

import java.util.Locale;

/**
 * Every check. The level, rating and feature here are the built-in defaults;
 * checks.toml can move a check to another level.
 */
public enum Check {
    // ---------- movement ----------
    SPEED(1, Rating.STRONG, "movement"),
    FLY(1, Rating.STRONG, "movement"),
    JUMP(1, Rating.STRONG, "movement"),
    STEP(1, Rating.STRONG, "movement"),
    GROUND_SPOOF(1, Rating.STRONG, "movement"),
    JESUS(1, Rating.STRONG, "movement"),
    NO_SLOW(2, Rating.STRONG, "movement"),
    FAST_CLIMB(1, Rating.STRONG, "movement"),
    WALL_CLIMB(1, Rating.STRONG, "movement"),
    SPRINT(1, Rating.MEDIUM, "movement"),
    ELYTRA(1, Rating.MEDIUM, "movement"),
    TIMER(1, Rating.MEDIUM, "movement"),
    BLINK(1, Rating.MEDIUM, "movement"),
    VEHICLE(1, Rating.MEDIUM, "movement"),
    PHASE(1, Rating.STRONG, "movement"),

    // ---------- combat ----------
    REACH(2, Rating.STRONG, "combat"),
    HITBOX(2, Rating.MEDIUM, "combat"),
    KILL_AURA(3, Rating.MEDIUM, "combat"),
    AUTO_CLICKER(2, Rating.MEDIUM, "combat"),
    AUTO_BLOCK(2, Rating.STRONG, "combat"),
    CRITICALS(2, Rating.MEDIUM, "combat"),
    VELOCITY(2, Rating.MEDIUM, "combat"),
    HIT_THROUGH_WALLS(3, Rating.WEAK, "combat"),
    AIM(3, Rating.MEDIUM, "combat"),
    AUTO_TOTEM(3, Rating.MEDIUM, "combat"),

    // ---------- world ----------
    FAST_BREAK(2, Rating.STRONG, "world"),
    NUKER(3, Rating.STRONG, "world"),
    BLOCK_REACH(2, Rating.STRONG, "world"),
    FAST_PLACE(2, Rating.STRONG, "world"),
    SCAFFOLD(3, Rating.MEDIUM, "world"),
    TOWER(3, Rating.MEDIUM, "world"),
    INTERACT_THROUGH_WALLS(3, Rating.WEAK, "world"),
    UNSEEN_CONTAINER(3, Rating.WEAK, "world"),
    INVENTORY(2, Rating.WEAK, "world"),

    // ---------- packets ----------
    BAD_PACKETS(3, Rating.STRONG, "packets"),
    TRANSACTION_DELAY(1, Rating.MEDIUM, "packets"),
    PACKET_FLOOD(5, Rating.STRONG, "packets"),
    PING_SPOOF(2, Rating.MEDIUM, "packets"),
    PATHING_BOT(1, Rating.WEAK, "packets"),
    CHANNEL_ABUSE(4, Rating.STRONG, "channels"),

    // ---------- items ----------
    OVERSTACKED(4, Rating.STRONG, "items"),
    OVERSIZED_ITEM(5, Rating.STRONG, "items"),
    OVER_ENCHANTED(4, Rating.STRONG, "items"),
    CREATIVE_ITEM(4, Rating.STRONG, "items"),
    DUPE(4, Rating.MEDIUM, "items"),

    // ---------- mining, esp ----------
    XRAY_PATTERN(3, Rating.WEAK, "mining"),
    DECOY_ORE(3, Rating.MEDIUM, "decoys"),
    ESP_AIM(3, Rating.WEAK, "esp_aim"),

    // ---------- other ----------
    ECONOMY(4, Rating.WEAK, "economy"),
    MACRO(1, Rating.WEAK, "macros"),
    COMBAT_LOG(2, Rating.STRONG, "combat_log"),
    ALT(4, Rating.WEAK, "alts"),
    VPN(1, Rating.STRONG, "vpn"),
    CLIENT_BRAND(1, Rating.WEAK, "client_brand"),
    UNKNOWN_CHANNEL(5, Rating.STRONG, "mod_check"),
    SIGN_PROBE(5, Rating.STRONG, "sign_probe"),
    REPEAT_OFFENDER(5, Rating.STRONG, "enabled");

    public enum Rating { STRONG, MEDIUM, WEAK }

    public final int level;
    public final Rating rating;
    public final String feature;

    Check(int level, Rating rating, String feature) {
        this.level = level;
        this.rating = rating;
        this.feature = feature;
    }

    /** "fast_break" - the name used in config, commands and permissions. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** "Fast Break" - the name staff see. */
    public String display() {
        StringBuilder b = new StringBuilder();
        for (String w : name().split("_")) {
            if (!b.isEmpty()) b.append(' ');
            b.append(w.charAt(0)).append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return b.toString();
    }

    public static Check byId(String id) {
        for (Check c : values()) if (c.id().equalsIgnoreCase(id)) return c;
        return null;
    }
}
