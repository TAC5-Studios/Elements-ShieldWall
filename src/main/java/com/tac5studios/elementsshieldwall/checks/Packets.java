package com.tac5studios.elementsshieldwall.checks;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.config.Msg;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.core.Logs;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.net.Transactions;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Packet checks: bad packets, packet flood, pong order, ping spoof, pathing bots, mod channel limits. */
public final class Packets {

    private static MinecraftServer server;
    /** Per connection: {window start ms, count, kicked}. Covers login and configuration too. */
    private static final Map<Connection, long[]> FLOOD = Collections.synchronizedMap(new WeakHashMap<>());

    private Packets() {}

    public static void server(MinecraftServer s) {
        server = s;
    }

    // =====================================================================
    // every incoming packet (network thread)
    // =====================================================================

    /** Returns true to drop the packet. */
    public static boolean onIncoming(Connection conn, Packet<?> pk) {
        if (!Features.on("packets") || server == null) return false;
        long now = System.currentTimeMillis();
        long[] f = FLOOD.computeIfAbsent(conn, k -> new long[]{now, 0, 0});
        if (f[2] != 0) return true;
        if (now - f[0] >= 1000) {
            f[0] = now;
            f[1] = 0;
        }
        f[1]++;
        int max = Cfg.of(Check.PACKET_FLOOD).inum("max_packets_per_second", 400);
        if (f[1] <= max) return false;
        f[2] = 1;
        PacketListener l = conn.getPacketListener();
        String what = pk.type().id().toString();
        long count = f[1];
        server.execute(() -> {
            Logs.event("Packet flood from " + conn.getLoggableAddress(true) + ": over " + count + " packets in a second (" + what + ")");
            if (l instanceof ServerGamePacketListenerImpl g) {
                PData d = PData.get(g.player);
                if (d != null && count >= Cfg.of(Check.PACKET_FLOOD).inum("hard_limit", 2000)) {
                    Flags.flag(d, Check.PACKET_FLOOD, "over " + count + " packets in one second (" + what + ")");
                }
                g.disconnect(Msg.get("packets.flood", "&cToo many packets."));
            } else {
                conn.disconnect(Msg.get("packets.flood", "&cToo many packets."));
            }
        });
        return true;
    }

    // =====================================================================
    // pongs and sent packets
    // =====================================================================

    /** Network thread. */
    public static void onPong(ServerCommonPacketListenerImpl listener, int id) {
        if (!(listener instanceof ServerGamePacketListenerImpl g)) return;
        PData d = PData.get(g.player);
        if (d == null) return;
        String bad = Transactions.onPong(d, id);
        if (bad != null && server != null) server.execute(() -> Flags.flag(d, Check.BAD_PACKETS, bad));
    }

    public static void onSent(ServerCommonPacketListenerImpl listener, Packet<?> pk) {
        if (!(listener instanceof ServerGamePacketListenerImpl g) || pk instanceof ClientboundPingPacket) return;
        ServerPlayer p = g.player;
        PData d = PData.get(p);
        if (d == null) return;
        if (pk instanceof ClientboundSetCarriedItemPacket) d.packets.lastSlot = -1;
        if (pk instanceof net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket bu) Mining.onBlockPacket(p, bu.getPos());
        else if (pk instanceof net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket su) su.runUpdates((pos, st) -> Mining.onBlockPacket(p, pos.immutable()));
        if (!Features.on("enabled")) return;
        try {
            Transactions.onSend(p, d, pk);
        } catch (RuntimeException e) {
            ElementsShieldWall.LOGGER.debug("[ShieldWall] transaction: {}", e.toString());
        }
    }

    // =====================================================================
    // bad packets
    // =====================================================================

    public static void onSlot(ServerPlayer p, ServerboundSetCarriedItemPacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        int slot = pk.getSlot();
        if (slot == d.packets.lastSlot && slot == p.getInventory().selected) {
            if (Flags.flag(d, Check.BAD_PACKETS, "selected the slot already held (" + slot + ")")) ci.cancel();
        }
        d.packets.lastSlot = slot;
    }

    public static void onAbilities(ServerPlayer p, ServerboundPlayerAbilitiesPacket pk) {
        PData d = PData.get(p);
        if (d == null || !pk.isFlying() || p.mayFly() || Transactions.pending(d, Transactions.ABILITIES)) return;
        Flags.flag(d, Check.BAD_PACKETS, "asked to fly without being allowed to");
    }

    // =====================================================================
    // per move packet: pathing bots
    // =====================================================================

    public static void onMovePacket(PData d, ServerboundMovePlayerPacket pk) {
        if (!pk.hasPosition()) return;
        PData.Packets s = d.packets;
        float yaw = pk.hasRotation() ? pk.getYRot(0) : d.combat.lastYaw;
        double moved = d.player == null ? 0 : Math.abs(pk.getX(d.player.getX()) - d.player.getX()) + Math.abs(pk.getZ(d.player.getZ()) - d.player.getZ());
        if (moved < 0.05) return;
        float w = Mth.wrapDegrees(yaw);
        if (Math.abs(w / 45f - Math.round(w / 45f)) < 1e-5) s.pathRound++;
        else s.pathRound = Math.max(0, s.pathRound - 20);
        if (s.pathRound > Cfg.of(Check.PATHING_BOT).inum("ticks", 1200)) {
            s.pathRound = 0;
            Flags.flag(d, Check.PATHING_BOT, "walked with the exact same snapped heading for a minute");
        }
    }

    // =====================================================================
    // every second: ping spoof
    // =====================================================================

    public static void second(PData d) {
        if (d.player == null || !Flags.active(d, Check.PING_SPOOF)) return;
        int ka = d.player.connection.latency();
        double tr = d.trans.rtt;
        if (tr < 0 || d.ticks < 200) return;
        double gap = ka - tr;
        if (gap > Math.max(Cfg.of(Check.PING_SPOOF).num("max_gap_ms", 300), tr)) {
            d.packets.pingSpoofBuf += 1;
            if (d.packets.pingSpoofBuf > Cfg.of(Check.PING_SPOOF).num("seconds", 15)) {
                d.packets.pingSpoofBuf = 0;
                Flags.flag(d, Check.PING_SPOOF, "keep-alive ping " + ka + " ms but real ping " + Math.round(tr) + " ms");
            }
        } else {
            d.packets.pingSpoofBuf = Math.max(0, d.packets.pingSpoofBuf - 1);
        }
    }

    // =====================================================================
    // mod channel limits (network thread)
    // =====================================================================

    /** Returns true to drop the payload. */
    public static boolean channel(ServerGamePacketListenerImpl g, ServerboundCustomPayloadPacket pk) {
        if (!Features.on("channels")) return false;
        String id = pk.payload().type().id().toString();
        if (id.startsWith("minecraft:") || id.startsWith("neoforge:") || id.startsWith("c:")) return false;
        PData d = PData.get(g.player);
        if (d == null || Flags.exempt(d, Check.CHANNEL_ABUSE)) return false;
        String key = "channels.\"" + id + "\".";
        int max = Cfg.CHANNELS.num(key + "max_per_second", Cfg.CHANNELS.num("default.max_per_second", 60));
        long now = System.currentTimeMillis();
        String reason = null;
        synchronized (d.packets) {
            long[] r = d.packets.channelRate.computeIfAbsent(id, k -> new long[]{now, 0});
            if (now - r[0] >= 1000) {
                r[0] = now;
                r[1] = 0;
            }
            r[1]++;
            if (r[1] > max) reason = id + " sent " + r[1] + " times in one second (max " + max + ")";
        }
        if (reason == null && !d.channels.isEmpty() && !d.channels.contains(id) && Cfg.CHANNELS.bool("flag_unregistered", true)) {
            reason = "sent on " + id + ", a channel its client never registered";
        }
        if (reason == null) {
            String menu = Cfg.CHANNELS.str(key + "requires_menu", "");
            if (!menu.isEmpty()) {
                String open = g.player.containerMenu.getClass().getName();
                if (!open.equals(menu) && !open.endsWith("." + menu) && !open.endsWith("$" + menu)) reason = "sent " + id + " with its screen closed";
            }
        }
        if (reason == null) return false;
        String r2 = reason;
        if (server != null) server.execute(() -> Flags.flag(d, Check.CHANNEL_ABUSE, r2));
        return Cfg.of(Check.CHANNEL_ABUSE).prevent;
    }
}
