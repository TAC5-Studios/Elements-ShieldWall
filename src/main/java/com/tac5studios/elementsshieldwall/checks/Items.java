package com.tac5studios.elementsshieldwall.checks;

import com.electronwill.nightconfig.core.Config;
import com.mojang.serialization.JsonOps;
import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.config.Msg;
import com.tac5studios.elementsshieldwall.core.Alerts;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.core.Io;
import com.tac5studios.elementsshieldwall.core.Logs;
import com.tac5studios.elementsshieldwall.data.Json;
import com.tac5studios.elementsshieldwall.data.PData;
import io.netty.buffer.Unpooled;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

import java.nio.file.Path;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Illegal items, the dupe tracker and the daily item count audit. */
public final class Items {

    public static final String UID = "elements_shieldwall:uid";
    private static Set<String> creativeOnly = Set.of();
    private static boolean spawnEggs = true;
    private static List<String> trackedIds = List.of();
    private static List<TagKey<Item>> trackedTags = List.of();
    private static List<Config> rules = List.of();

    /** uid -> {item id, last holder uuid, first seen ms}. */
    public static class Registry {
        public Map<String, String[]> seen = new ConcurrentHashMap<>();
        public Map<String, Map<String, Integer>> audit = new LinkedHashMap<>();
        public String lastAudit = "";
    }

    private static Registry reg = new Registry();
    private static boolean regDirty;

    private Items() {}

    public static void reload() {
        creativeOnly = new HashSet<>(Cfg.ITEMS.strings("creative_only"));
        spawnEggs = Cfg.ITEMS.bool("spawn_eggs_creative_only", true);
        List<String> ids = new ArrayList<>();
        List<TagKey<Item>> tags = new ArrayList<>();
        for (String s : Cfg.ITEMS.strings("tracked_items")) {
            if (s.startsWith("#")) {
                ResourceLocation rl = ResourceLocation.tryParse(s.substring(1));
                if (rl != null) tags.add(TagKey.create(Registries.ITEM, rl));
            } else {
                ids.add(s);
            }
        }
        trackedIds = ids;
        trackedTags = tags;
        rules = Cfg.ITEMS.tables("item_rules");
    }

    public static void load() {
        Registry r = Json.read(Json.dir().resolve("dupes.json"), Registry.class);
        reg = r == null ? new Registry() : r;
        if (reg.seen == null) reg.seen = new ConcurrentHashMap<>();
        else reg.seen = new ConcurrentHashMap<>(reg.seen);
        if (reg.audit == null) reg.audit = new LinkedHashMap<>();
    }

    public static void save() {
        if (!regDirty) return;
        regDirty = false;
        String text = Json.GSON.toJson(reg);
        Io.file(() -> Json.write(Json.dir().resolve("dupes.json"), text));
    }

    // =====================================================================
    // hooks
    // =====================================================================

    public static void onClick(ServerPlayer p, ServerboundContainerClickPacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        if (d.frozen || d.guardLocked || d.jailed) {
            ci.cancel();
            p.containerMenu.sendAllDataToRemote();
            return;
        }
        if (pk.getContainerId() != p.containerMenu.containerId && pk.getContainerId() != 0 && Flags.active(d, Check.BAD_PACKETS)) {
            d.extra.merge("badClick", 1, (a, b) -> (Integer) a + 1);
            if ((Integer) d.extra.get("badClick") >= 5) {
                d.extra.put("badClick", 0);
                Flags.flag(d, Check.BAD_PACKETS, "clicked in a container that isn't open");
            }
        }
        if (Flags.active(d, Check.INVENTORY)) {
            PData.WorldState w = d.world;
            if (w.clicksTick != d.ticks) {
                w.clicksTick = d.ticks;
                w.clicksThisTick = 0;
            }
            w.clicksThisTick++;
            int max = Cfg.of(Check.INVENTORY).inum("max_clicks_per_tick", 10);
            if (w.clicksThisTick > max) Flags.flag(d, Check.INVENTORY, w.clicksThisTick + " inventory clicks in one tick");
        }
    }

    public static void afterClick(ServerPlayer p, ServerboundContainerClickPacket pk) {
        PData d = PData.get(p);
        if (d == null || !Features.on("items")) return;
        AbstractContainerMenu menu = p.containerMenu;
        List<Slot> slots = new ArrayList<>();
        for (int i : pk.getChangedSlots().keySet()) if (i >= 0 && i < menu.slots.size()) slots.add(menu.getSlot(i));
        if (pk.getSlotNum() >= 0 && pk.getSlotNum() < menu.slots.size()) slots.add(menu.getSlot(pk.getSlotNum()));
        for (Slot s : slots) {
            ItemStack st = s.getItem();
            if (!st.isEmpty() && check(d, p, st, "inventory")) s.set(ItemStack.EMPTY);
        }
        ItemStack carried = menu.getCarried();
        if (!carried.isEmpty() && check(d, p, carried, "cursor")) menu.setCarried(ItemStack.EMPTY);
        if (!noneTracked()) dupeScan(d, p, false);
        Combat.totemCheck(p);
    }

    /** Creative slot packets from someone not in creative: vanilla ignores them, the client never sends them. */
    public static void onCreativeSlot(ServerPlayer p, ServerboundSetCreativeModeSlotPacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        if (!p.isCreative()) {
            if (Flags.flag(d, Check.BAD_PACKETS, "sent a creative inventory packet in survival")) ci.cancel();
            return;
        }
        ItemStack st = pk.itemStack();
        if (!st.isEmpty() && oversized(p, st) > Cfg.ITEMS.num("max_item_bytes", 65536)) {
            if (Flags.flag(d, Check.OVERSIZED_ITEM, "creative item with " + oversized(p, st) + " bytes of data")) ci.cancel();
        }
    }

    public static void onPickup(ServerPlayer p, ItemStack st) {
        PData d = PData.get(p);
        if (d == null || !Features.on("items") || st.isEmpty()) return;
        if (check(d, p, st, "pickup")) st.setCount(0);
        if (!noneTracked()) dupeScan(d, p, false);
    }

    /** On join: the whole inventory. */
    public static void onJoin(ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null || !Features.on("items")) return;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && check(d, p, st, "join")) inv.setItem(i, ItemStack.EMPTY);
        }
        if (!noneTracked()) dupeScan(d, p, false);
    }

    public static void onContainerOpen(ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null || noneTracked() || !Features.on("items")) return;
        dupeScan(d, p, true);
    }

    // =====================================================================
    // the checks
    // =====================================================================

    /** Returns true if the item must be removed. */
    private static boolean check(PData d, ServerPlayer p, ItemStack st, String where) {
        if (p.isCreative() || allowed(st)) return false;
        String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
        if (st.getCount() > st.getMaxStackSize()) {
            if (act(d, p, st, Check.OVERSTACKED, id + " x" + st.getCount() + " (max " + st.getMaxStackSize() + ") in " + where, "overstacked", "remove")) return true;
        }
        if (!st.getComponentsPatch().isEmpty()) {
            int bytes = oversized(p, st);
            int max = Cfg.ITEMS.num("max_item_bytes", 65536);
            if (bytes > max && act(d, p, st, Check.OVERSIZED_ITEM, id + " with " + bytes + " bytes of data", "oversized", "remove")) return true;
            String ench = overEnchant(st);
            if (ench != null && act(d, p, st, Check.OVER_ENCHANTED, id + " " + ench, "over_enchanted", "alert")) return true;
        }
        if (creativeOnly.contains(id) || spawnEggs && st.getItem() instanceof SpawnEggItem) {
            return act(d, p, st, Check.CREATIVE_ITEM, id + " in survival (" + where + ")", "creative_only", "alert");
        }
        return false;
    }

    private static boolean act(PData d, ServerPlayer p, ItemStack st, Check c, String detail, String key, String def) {
        if (!Flags.active(d, c)) return false;
        String action = Cfg.ITEMS.str("actions." + key, def);
        // The same item counts once a minute, however often it's moved around (items that are removed always count).
        if (!"remove".equals(action)) {
            @SuppressWarnings("unchecked")
            java.util.Map<String, Long> seen = (java.util.Map<String, Long>) d.extra.computeIfAbsent("items_seen", k -> new java.util.HashMap<String, Long>());
            String sig = c.id() + "|" + BuiltInRegistries.ITEM.getKey(st.getItem());
            long now = System.currentTimeMillis();
            Long last = seen.get(sig);
            if (last != null && now - last < Cfg.ITEMS.num("repeat_seconds", 60) * 1000L) return false;
            seen.put(sig, now);
        }
        Flags.flag(d, c, detail);
        switch (action) {
            case "remove" -> {
                backup(p, st, c.id());
                p.sendSystemMessage(Msg.get("items.removed", "&cAn item that breaks the server's rules was taken. Staff have a copy."));
                return true;
            }
            case "kick" -> p.connection.disconnect(Msg.get("items.kick", "&cYou were flagged by ShieldWall."));
            case "command" -> com.tac5studios.elementsshieldwall.core.Punish.command(Cfg.ITEMS.str("actions." + key + "_command", ""), p.getGameProfile().getName());
            default -> {
            }
        }
        return false;
    }

    static int oversized(ServerPlayer p, ItemStack st) {
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), p.registryAccess(),
                net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        try {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, st);
            return buf.readableBytes();
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE;
        } finally {
            buf.release();
        }
    }

    private static String overEnchant(ItemStack st) {
        for (var comp : List.of(DataComponents.ENCHANTMENTS, DataComponents.STORED_ENCHANTMENTS)) {
            ItemEnchantments e = st.get(comp);
            if (e == null || e.isEmpty()) continue;
            for (var entry : e.entrySet()) {
                Holder<Enchantment> h = entry.getKey();
                int lvl = entry.getIntValue();
                String key = h.unwrapKey().map(k -> k.location().toString()).orElse("?");
                int max = Cfg.ITEMS.num("max_enchant_level.\"" + key + "\"", h.value().getMaxLevel());
                if (lvl > max) return key + " " + lvl + " (max " + max + ")";
            }
        }
        return null;
    }

    /** item_rules: crate gear and the like, by id or tag, optionally narrowed by a custom data key. */
    private static boolean allowed(ItemStack st) {
        if (rules.isEmpty()) return false;
        String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
        for (Config r : rules) {
            boolean match = r.get("item") instanceof String s && s.equals(id);
            if (r.get("tag") instanceof String t) {
                ResourceLocation rl = ResourceLocation.tryParse(t.startsWith("#") ? t.substring(1) : t);
                if (rl != null && st.is(TagKey.create(Registries.ITEM, rl))) match = true;
            }
            if (!match) continue;
            if (r.get("custom_data") instanceof String key && !key.isEmpty()) {
                CustomData cd = st.get(DataComponents.CUSTOM_DATA);
                if (cd == null || !cd.contains(key)) continue;
            }
            return true;
        }
        return false;
    }

    private static void backup(ServerPlayer p, ItemStack st, String why) {
        String json;
        try {
            json = ItemStack.CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE, p.registryAccess()), st).getOrThrow().toString();
        } catch (RuntimeException e) {
            json = "{\"item\":\"" + BuiltInRegistries.ITEM.getKey(st.getItem()) + "\",\"count\":" + st.getCount() + "}";
        }
        String file = LocalDate.now() + "/" + p.getGameProfile().getName() + "-" + why + "-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH-mm-ss-SSS")) + ".json";
        Path out = Logs.dir().resolve("items").resolve(file);
        String text = json;
        Io.file(() -> Json.write(out, text));
        Logs.event("Item taken from " + p.getGameProfile().getName() + " (" + why + "): saved to items/" + file);
    }

    // =====================================================================
    // dupe tracker
    // =====================================================================

    private static boolean noneTracked() {
        return trackedIds.isEmpty() && trackedTags.isEmpty();
    }

    private static boolean isTracked(ItemStack st) {
        if (st.isEmpty() || st.getMaxStackSize() > 1) return false;
        String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
        if (trackedIds.contains(id)) return true;
        for (TagKey<Item> t : trackedTags) if (st.is(t)) return true;
        return false;
    }

    private static String uid(ItemStack st) {
        CustomData cd = st.get(DataComponents.CUSTOM_DATA);
        if (cd == null || !cd.contains(UID)) return null;
        CompoundTag tag = cd.copyTag();
        return tag.getString(UID);
    }

    private static void dupeScan(PData d, ServerPlayer p, boolean container) {
        Map<String, Integer> here = new HashMap<>();
        List<ItemStack> all = new ArrayList<>();
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) all.add(inv.getItem(i));
        all.add(p.containerMenu.getCarried());
        if (container) for (Slot s : p.containerMenu.slots) if (s.container != inv) all.add(s.getItem());
        for (ItemStack st : all) {
            if (!isTracked(st)) continue;
            String u = uid(st);
            String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
            if (u == null) {
                String n = UUID.randomUUID().toString();
                CustomData.update(DataComponents.CUSTOM_DATA, st, t -> t.putString(UID, n));
                reg.seen.put(n, new String[]{id, p.getUUID().toString(), String.valueOf(System.currentTimeMillis())});
                regDirty = true;
                continue;
            }
            here.merge(u, 1, Integer::sum);
            String[] old = reg.seen.get(u);
            if (old != null && !old[1].equals(p.getUUID().toString())) {
                ServerPlayer other = p.server.getPlayerList().getPlayer(UUID.fromString(old[1]));
                if (other != null && holds(other, u)) {
                    dupe(d, p, st, u, id, "also held by " + other.getGameProfile().getName());
                    continue;
                }
            }
            reg.seen.put(u, new String[]{id, p.getUUID().toString(), old == null ? String.valueOf(System.currentTimeMillis()) : old[2]});
            regDirty = true;
        }
        for (var e : here.entrySet()) {
            if (e.getValue() < 2) continue;
            for (ItemStack st : all) {
                if (e.getKey().equals(uid(st))) {
                    dupe(d, p, st, e.getKey(), BuiltInRegistries.ITEM.getKey(st.getItem()).toString(), e.getValue() + " copies in one place");
                    break;
                }
            }
        }
    }

    private static boolean holds(ServerPlayer p, String u) {
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) if (u.equals(uid(inv.getItem(i)))) return true;
        return false;
    }

    private static void dupe(PData d, ServerPlayer p, ItemStack st, String u, String id, String where) {
        Flags.flag(d, Check.DUPE, id + " copy " + u.substring(0, 8) + " " + where);
        Alerts.staff("&cDuped item: &f" + id + " &7(" + where + ") on " + p.getGameProfile().getName(), p.getGameProfile().getName());
        if (Cfg.ITEMS.bool("remove_dupes", false)) {
            backup(p, st.copy(), "dupe");
            st.setCount(0);
        }
    }

    /** Once a minute: run the daily audit at audit_time. */
    public static void minute() {
        save();
        if (noneTracked() || !Features.on("item_audit")) return;
        String today = LocalDate.now().toString();
        if (today.equals(reg.lastAudit)) return;
        LocalTime at;
        try {
            at = LocalTime.parse(Cfg.ITEMS.str("audit_time", "05:00"));
        } catch (RuntimeException e) {
            at = LocalTime.of(5, 0);
        }
        if (LocalTime.now().isBefore(at)) return;
        reg.lastAudit = today;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String[] v : reg.seen.values()) counts.merge(v[0], 1, Integer::sum);
        Map<String, Integer> prev = null;
        for (var e : reg.audit.entrySet()) prev = e.getValue();
        reg.audit.put(today, counts);
        while (reg.audit.size() > 30) reg.audit.remove(reg.audit.keySet().iterator().next());
        regDirty = true;
        if (prev == null) return;
        int jump = Cfg.ITEMS.num("audit_jump_percent", 20);
        for (var e : counts.entrySet()) {
            int before = prev.getOrDefault(e.getKey(), 0);
            if (before >= 5 && e.getValue() > before * (100 + jump) / 100) {
                Alerts.staff("&eItem audit: &f" + e.getKey() + " &7went from " + before + " to " + e.getValue() + " copies since yesterday", null);
                Logs.event("Item audit: " + e.getKey() + " " + before + " -> " + e.getValue());
            }
        }
        ElementsShieldWall.LOGGER.debug("[ShieldWall] item audit done");
    }
}
