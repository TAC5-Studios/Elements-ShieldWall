package com.tac5studios.elementsshieldwall.core;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.data.Json;
import com.tac5studios.elementsshieldwall.data.PData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * /shieldwall learn <minutes>: every check is silent and the highest value seen per check is recorded with the gear
 * and effects the player had. When it ends, suggested gear_overrides go to learned_overrides.toml.
 */
public final class Learn {

    private static long until;
    private static final Map<String, Seen> SEEN = new LinkedHashMap<>();

    private record Seen(String check, double amount, String gear, String effects, String player, String detail) {}

    private Learn() {}

    public static boolean on() {
        if (until == 0) return false;
        if (System.currentTimeMillis() > until) {
            finish();
            return false;
        }
        return true;
    }

    public static void start(int minutes) {
        until = System.currentTimeMillis() + minutes * 60_000L;
        SEEN.clear();
        Logs.event("Learning mode on for " + minutes + " minutes");
    }

    public static long left() {
        return Math.max(0, until - System.currentTimeMillis());
    }

    public static synchronized void record(PData d, Check c, double amount, String detail) {
        ServerPlayer p = d.player;
        String gear = gear(p);
        String key = c.id() + "|" + gear;
        Seen old = SEEN.get(key);
        if (old == null || amount > old.amount) {
            StringBuilder fx = new StringBuilder();
            if (p != null) for (MobEffectInstance e : p.getActiveEffects()) fx.append(e.getEffect().getRegisteredName()).append(' ').append(e.getAmplifier() + 1).append(", ");
            SEEN.put(key, new Seen(c.id(), amount, gear, fx.toString(), d.name, detail));
        }
    }

    private static String gear(ServerPlayer p) {
        if (p == null) return "";
        List<String> items = new ArrayList<>();
        for (EquipmentSlot s : EquipmentSlot.values()) {
            ItemStack st = p.getItemBySlot(s);
            if (!st.isEmpty()) items.add(BuiltInRegistries.ITEM.getKey(st.getItem()).toString());
        }
        return String.join(",", items);
    }

    public static synchronized void finish() {
        if (until == 0) return;
        until = 0;
        StringBuilder b = new StringBuilder("# Written by /shieldwall learn on " + LocalDateTime.now() + "\n");
        b.append("# Highest value seen per check and gear set. Copy the entries you want into exempt_mods.toml gear_overrides.\n\n");
        for (Seen s : SEEN.values()) {
            String first = s.gear.isEmpty() ? "" : s.gear.split(",")[0];
            b.append("# ").append(s.check).append(" by ").append(s.player).append(": ").append(s.detail).append('\n');
            b.append("# effects: ").append(s.effects).append('\n');
            b.append("[[gear_overrides]]\nitem = \"").append(first).append("\"\n");
            switch (s.check) {
                case "reach", "hitbox" -> b.append("reach_bonus = ").append(String.format(java.util.Locale.ROOT, "%.2f", s.amount + 0.1)).append('\n');
                case "block_reach" -> b.append("block_reach_bonus = ").append(String.format(java.util.Locale.ROOT, "%.2f", s.amount + 0.1)).append('\n');
                case "speed" -> b.append("speed_multiplier = ").append(String.format(java.util.Locale.ROOT, "%.2f", 1.0 + s.amount + 0.05)).append('\n');
                case "jump", "fly" -> b.append("jump_bonus = ").append(String.format(java.util.Locale.ROOT, "%.2f", s.amount + 0.05)).append('\n');
                case "step" -> b.append("step_bonus = ").append(String.format(java.util.Locale.ROOT, "%.2f", s.amount + 0.05)).append('\n');
                case "auto_clicker" -> b.append("cps_bonus = ").append((int) Math.ceil(s.amount + 2)).append('\n');
                default -> b.append("skip = [\"").append(s.check).append("\"]\n");
            }
            b.append('\n');
        }
        Path p = Json.dir().resolve("learned_overrides.toml");
        String text = b.toString();
        Io.file(() -> Json.write(p, text));
        Logs.event("Learning mode ended: " + SEEN.size() + " entries written to learned_overrides.toml");
        Alerts.staffQuiet("&7Learning mode ended. " + SEEN.size() + " suggestions written to learned_overrides.toml.", null);
    }
}
