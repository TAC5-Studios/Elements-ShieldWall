package com.tac5studios.elementsshieldwall.join;

import com.mojang.serialization.DynamicOps;
import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Alerts;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.core.Logs;
import com.tac5studios.elementsshieldwall.data.PData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundOpenSignEditorPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Sign-translation probe (own code): a sign only this player sees is opened and closed at once. The client fills
 * its lines with its own language text and sends them back, so a translation key that resolves shows which
 * client-side mods have text loaded. Line 1 is a vanilla key (the probe works), line 2 a NeoForge key
 * (the brand is real), lines 3-4 keys from sign_probe.keys.
 */
@SuppressWarnings("resource") // Level is only read, never owned
public final class SignProbe {

    private static MinecraftServer server;

    private static final class Probe {
        BlockPos pos;
        List<String> keys;
        String marker;
        int sentTick;
        int tries;
        int batch;
        boolean confirming;
    }

    private SignProbe() {}

    public static void server(MinecraftServer s) {
        server = s;
    }

    public static void schedule(PData d) {
        if (!Features.on("sign_probe") || !Features.on("mod_check")) return;
        Probe pr = new Probe();
        pr.sentTick = d.ticks + Cfg.JOIN.num("sign_probe.delay_ticks", 60);
        pr.batch = 0;
        d.extra.put("probe", pr);
    }

    /** Every tick for each player: send when due, retry when unanswered. */
    public static void tick(PData d) {
        if (!(d.extra.get("probe") instanceof Probe pr) || d.player == null) return;
        if (pr.pos == null) {
            if (d.ticks >= pr.sentTick) send(d, pr);
            return;
        }
        if (d.ticks - pr.sentTick > Cfg.JOIN.num("sign_probe.timeout_ticks", 100)) {
            restore(d.player, pr.pos);
            pr.tries++;
            pr.pos = null;
            if (pr.tries >= 3) {
                d.extra.remove("probe");
                Logs.session("PROBE " + d.name + " never answered the sign probe");
                Alerts.staffQuiet("&e" + d.name + " &7didn't answer the sign probe (3 tries). Bots and some proxies do this.", d.name);
                return;
            }
            pr.sentTick = d.ticks + 20;
        }
    }

    private static List<String> keysFor(int batch) {
        List<String> all = Cfg.JOIN.strings("sign_probe.keys");
        List<String> out = new ArrayList<>();
        out.add("key.jump");
        out.add("fml.menu.mods");
        for (int i = batch * 2; i < all.size() && out.size() < 4; i++) out.add(all.get(i));
        return out;
    }

    private static void send(PData d, Probe pr) {
        ServerPlayer p = d.player;
        BlockPos pos = new BlockPos(p.getBlockX(), p.level().getMinBuildHeight(), p.getBlockZ());
        pr.pos = pos;
        pr.keys = keysFor(pr.batch);
        pr.marker = "sw" + UUID.randomUUID().toString().substring(0, 8);
        pr.sentTick = d.ticks;
        Component[] lines = new Component[4];
        for (int i = 0; i < 4; i++) {
            lines[i] = i < pr.keys.size() ? Component.translatableWithFallback(pr.keys.get(i), pr.marker) : Component.empty();
        }
        BlockState sign = Blocks.OAK_SIGN.defaultBlockState();
        SignText text = new SignText(lines, lines, DyeColor.BLACK, false);
        DynamicOps<Tag> ops = p.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag tag = new CompoundTag();
        SignText.DIRECT_CODEC.encodeStart(ops, text).result().ifPresent(t -> tag.put("front_text", t));
        SignText.DIRECT_CODEC.encodeStart(ops, new SignText()).result().ifPresent(t -> tag.put("back_text", t));
        tag.putBoolean("is_waxed", false);
        SignBlockEntity be = new SignBlockEntity(pos, sign);
        be.setLevel(p.level());
        p.connection.send(new ClientboundBlockUpdatePacket(pos, sign));
        p.connection.send(ClientboundBlockEntityDataPacket.create(be, (b, ra) -> tag));
        p.connection.send(new ClientboundOpenSignEditorPacket(pos, true));
        p.connection.send(new ClientboundContainerClosePacket(0));
        restore(p, pos);
    }

    private static void restore(ServerPlayer p, BlockPos pos) {
        p.connection.send(new ClientboundBlockUpdatePacket(p.level(), pos));
    }

    /** Network thread. Returns true when this was our probe's answer (vanilla never sees it). */
    public static boolean onSign(ServerPlayer p, ServerboundSignUpdatePacket pk) {
        PData d = PData.get(p);
        if (d == null || !(d.extra.get("probe") instanceof Probe pr) || pr.pos == null || !pr.pos.equals(pk.getPos())) return false;
        String[] lines = pk.getLines().clone();
        if (server != null) server.execute(() -> answer(d, pr, lines));
        return true;
    }

    private static void answer(PData d, Probe pr, String[] lines) {
        pr.pos = null;
        List<String> keys = pr.keys;
        boolean control = lines.length > 0 && !lines[0].equals(pr.marker) && !lines[0].equals(keys.get(0));
        if (!control) {
            d.extra.remove("probe");
            Logs.session("PROBE " + d.name + " blocked the sign probe");
            Alerts.staffQuiet("&e" + d.name + " &7blocks the sign probe (vanilla text didn't resolve).", d.name);
            return;
        }
        boolean neo = lines.length > 1 && !lines[1].equals(pr.marker) && !lines[1].equals(keys.get(1));
        if (!neo && "neoforge".equals(d.brand)) {
            Flags.flag(d, Check.CLIENT_BRAND, "says it is NeoForge but has no NeoForge text");
        }
        List<String> hits = new ArrayList<>();
        for (int i = 2; i < keys.size() && i < lines.length; i++) {
            if (!lines[i].equals(pr.marker) && !lines[i].equals(keys.get(i))) hits.add(keys.get(i));
        }
        if (!hits.isEmpty()) {
            if (!pr.confirming) {
                pr.confirming = true; // the probe is run again before anything happens
                pr.sentTick = d.ticks + 10;
                return;
            }
            Flags.flag(d, Check.SIGN_PROBE, "client has text for " + String.join(", ", hits));
            d.extra.remove("probe");
            return;
        }
        pr.confirming = false;
        List<String> all = Cfg.JOIN.strings("sign_probe.keys");
        pr.batch++;
        if (pr.batch * 2 < all.size()) {
            pr.tries = 0;
            pr.sentTick = d.ticks + 5;
        } else {
            d.extra.remove("probe");
            Logs.session("PROBE " + d.name + " clean");
        }
    }
}
