package com.tac5studios.elementsshieldwall.util;

import com.electronwill.nightconfig.core.Config;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.data.PData;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * gear_overrides from exempt_mods.toml: gear whose bonus only exists on the client.
 * Matched by item id or tag, optionally narrowed by a custom data key (never by name alone).
 */
public final class Gear {

    public record Bonus(double reach, double blockReach, double speedMul, double jump, double step, int cps, Set<String> skip) {
        public static final Bonus NONE = new Bonus(0, 0, 1, 0, 0, 0, Set.of());
    }

    private record Rule(String item, TagKey<Item> tag, String data, Bonus bonus) {}

    private static List<Rule> rules = List.of();

    private Gear() {}

    public static void load() {
        List<Rule> out = new ArrayList<>();
        for (Config c : Cfg.EXEMPT.tables("gear_overrides")) {
            String item = str(c, "item");
            TagKey<Item> tag = null;
            String t = str(c, "tag");
            if (!t.isEmpty()) {
                ResourceLocation rl = ResourceLocation.tryParse(t.startsWith("#") ? t.substring(1) : t);
                if (rl != null) tag = TagKey.create(Registries.ITEM, rl);
            }
            if (item.isEmpty() && tag == null) continue;
            Set<String> skip = new HashSet<>();
            if (c.get("skip") instanceof List<?> l) for (Object o : l) skip.add(String.valueOf(o));
            out.add(new Rule(item, tag, str(c, "custom_data"), new Bonus(num(c, "reach_bonus", 0), num(c, "block_reach_bonus", 0),
                    num(c, "speed_multiplier", 1), num(c, "jump_bonus", 0), num(c, "step_bonus", 0), (int) num(c, "cps_bonus", 0), skip)));
        }
        rules = out;
    }

    private static String str(Config c, String k) {
        return c.get(k) instanceof String s ? s.trim() : "";
    }

    private static double num(Config c, String k, double d) {
        return c.get(k) instanceof Number n ? n.doubleValue() : d;
    }

    /** The combined bonus of everything the player holds or wears (cached for one second). */
    public static Bonus of(PData d) {
        if (rules.isEmpty() || d.player == null) return Bonus.NONE;
        Object cached = d.extra.get("gear");
        Object at = d.extra.get("gearAt");
        if (cached instanceof Bonus b && at instanceof Integer t && d.ticks - t < 20) return b;
        Bonus b = compute(d.player);
        d.extra.put("gear", b);
        d.extra.put("gearAt", d.ticks);
        return b;
    }

    private static Bonus compute(ServerPlayer p) {
        double reach = 0, block = 0, mul = 1, jump = 0, step = 0;
        int cps = 0;
        Set<String> skip = new HashSet<>();
        boolean any = false;
        List<ItemStack> worn = new ArrayList<>();
        for (EquipmentSlot s : EquipmentSlot.values()) worn.add(p.getItemBySlot(s));
        worn.addAll(Curios.stacks(p));
        for (ItemStack st : worn) {
            if (st.isEmpty()) continue;
            for (Rule r : rules) {
                if (!matches(r, st)) continue;
                any = true;
                reach = Math.max(reach, r.bonus.reach());
                block = Math.max(block, r.bonus.blockReach());
                mul = Math.max(mul, r.bonus.speedMul());
                jump = Math.max(jump, r.bonus.jump());
                step = Math.max(step, r.bonus.step());
                cps = Math.max(cps, r.bonus.cps());
                skip.addAll(r.bonus.skip());
            }
        }
        return any ? new Bonus(reach, block, mul, jump, step, cps, skip) : Bonus.NONE;
    }

    private static boolean matches(Rule r, ItemStack st) {
        boolean ok = !r.item.isEmpty() && BuiltInRegistries.ITEM.getKey(st.getItem()).toString().equals(r.item)
                || r.tag != null && st.is(r.tag);
        if (!ok) return false;
        if (r.data.isEmpty()) return true;
        CustomData cd = st.get(DataComponents.CUSTOM_DATA);
        return cd != null && cd.contains(r.data);
    }

    public static boolean skips(PData d, String check) {
        return of(d).skip().contains(check);
    }
}
