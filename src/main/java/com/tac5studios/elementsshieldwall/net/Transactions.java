package com.tac5studios.elementsshieldwall.net;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.data.PData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;


/**
 * Latency compensation. A vanilla ping goes out right after every packet that changes how the player can move;
 * its pong says the client has applied the change. Until then both the old and new state count as legal.
 * Play-phase ping ids come from the negative range (vanilla only uses id 0, during configuration).
 */
public final class Transactions {

    public static final int VELOCITY = 0, TELEPORT = 1, ATTRIBUTES = 2, ABILITIES = 3, EFFECT = 4, EXPLODE = 5, PASSENGERS = 6, BLOCK = 7;

    private Transactions() {}

    /** Called after the server sends a packet to this player. */
    public static void onSend(ServerPlayer p, PData d, Packet<?> pkt) {
        int type = classify(p, d, pkt);
        if (type < 0) return;
        Vec3 vec = null;
        if (pkt instanceof ClientboundSetEntityMotionPacket m) vec = new Vec3(m.getXa(), m.getYa(), m.getZa());
        else if (pkt instanceof ClientboundExplodePacket e) vec = new Vec3(e.getKnockbackX(), e.getKnockbackY(), e.getKnockbackZ());
        else if (pkt instanceof ClientboundBundlePacket b) {
            for (Packet<?> sub : b.subPackets()) {
                if (sub instanceof ClientboundSetEntityMotionPacket m && m.getId() == p.getId()) vec = new Vec3(m.getXa(), m.getYa(), m.getZa());
            }
        }
        int id;
        PData.Trans t = d.trans;
        synchronized (t) {
            if (type == BLOCK) {
                if (t.blockTick == d.ticks) return; // one block transaction per tick is enough
                t.blockTick = d.ticks;
            }
            id = t.nextId;
            t.nextId = t.nextId <= -1_000_000_000 ? -1 : t.nextId - 1;
            t.pending.addLast(new long[]{id, System.nanoTime(), type, 0});
            if (vec != null) t.vectors.put(id, vec);
            if (t.pending.size() > 2000) { // client stopped answering long ago
                long[] old = t.pending.pollFirst();
                if (old != null) t.vectors.remove((int) old[0]);
            }
        }
        if (type == VELOCITY || type == EXPLODE) d.move.lastVelTick = d.ticks;
        if (type == TELEPORT) d.move.teleportTick = d.ticks;
        p.connection.send(new ClientboundPingPacket(id));
    }

    private static int classify(ServerPlayer p, PData d, Packet<?> pkt) {
        int me = p.getId();
        if (pkt instanceof ClientboundSetEntityMotionPacket m) return m.getId() == me ? VELOCITY : -1;
        if (pkt instanceof ClientboundPlayerPositionPacket) return TELEPORT;
        if (pkt instanceof ClientboundUpdateAttributesPacket a) return a.getEntityId() == me ? ATTRIBUTES : -1;
        if (pkt instanceof ClientboundPlayerAbilitiesPacket) return ABILITIES;
        if (pkt instanceof ClientboundUpdateMobEffectPacket e) return e.getEntityId() == me ? EFFECT : -1;
        if (pkt instanceof ClientboundRemoveMobEffectPacket r) return r.entityId() == me ? EFFECT : -1;
        if (pkt instanceof ClientboundExplodePacket e) {
            return e.getKnockbackX() != 0 || e.getKnockbackY() != 0 || e.getKnockbackZ() != 0 ? EXPLODE : -1;
        }
        if (pkt instanceof ClientboundSetPassengersPacket sp) {
            if (sp.getVehicle() == me) return PASSENGERS;
            for (int i : sp.getPassengers()) if (i == me) return PASSENGERS;
            return -1;
        }
        if (pkt instanceof ClientboundBlockUpdatePacket b) return near(p, b.getPos()) ? BLOCK : -1;
        if (pkt instanceof ClientboundSectionBlocksUpdatePacket s) {
            boolean[] hit = {false};
            s.runUpdates((pos, state) -> {
                if (!hit[0] && near(p, pos)) hit[0] = true;
            });
            return hit[0] ? BLOCK : -1;
        }
        if (pkt instanceof ClientboundBundlePacket b) {
            for (Packet<?> sub : b.subPackets()) {
                int t = classify(p, d, sub);
                if (t >= 0) return t;
            }
        }
        return -1;
    }

    private static boolean near(ServerPlayer p, BlockPos pos) {
        return p.getBoundingBox().inflate(2.5).intersects(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1);
    }

    @SuppressWarnings("unused")
    private static boolean nearSection(ServerPlayer p, SectionPos s) {
        return Math.abs(SectionPos.blockToSectionCoord(p.getBlockX()) - s.x()) <= 1
                && Math.abs(SectionPos.blockToSectionCoord(p.getBlockZ()) - s.z()) <= 1;
    }

    /**
     * A pong arrived (network thread). Returns null when fine, or a bad-packet reason.
     */
    public static String onPong(PData d, int id) {
        if (id >= 0) return null; // not ours
        PData.Trans t = d.trans;
        long now = System.nanoTime();
        synchronized (t) {
            long[] head = t.pending.peekFirst();
            if (head == null) return "pong with nothing sent (" + id + ")";
            if (head[0] != id) {
                boolean found = false;
                for (long[] e : t.pending) if (e[0] == id) {
                    found = true;
                    break;
                }
                if (!found) return "unknown or repeated pong (" + id + ")";
                // out of order: everything before it is dropped
                while (!t.pending.isEmpty() && t.pending.peekFirst()[0] != id) {
                    long[] e = t.pending.pollFirst();
                    applied(d, e);
                }
                head = t.pending.pollFirst();
                if (head != null) applied(d, head);
                return "pong out of order (" + id + ")";
            }
            t.pending.pollFirst();
            double rtt = (now - head[1]) / 1_000_000.0;
            t.rtt = t.rtt < 0 ? rtt : t.rtt * 0.8 + rtt * 0.2;
            t.lastPong = System.currentTimeMillis();
            applied(d, head);
        }
        return null;
    }

    /** A transaction is done: the client has the new state. */
    private static void applied(PData d, long[] e) {
        PData.Trans t = d.trans;
        Vec3 v = t.vectors.remove((int) e[0]);
        if (e[2] == VELOCITY || e[2] == EXPLODE) {
            d.move.kb = v;
            d.move.kbMoves = 0;
        }
        if (e[2] == BLOCK) t.blockPongTick = d.ticks;
        t.lastAppliedTick = d.ticks;
    }

    /** Is a velocity or explosion still waiting for its pong? Returns the largest pending vector or null. */
    public static Vec3 pendingVelocity(PData d) {
        PData.Trans t = d.trans;
        Vec3 best = null;
        synchronized (t) {
            for (long[] e : t.pending) {
                if (e[3] != 0 || (e[2] != VELOCITY && e[2] != EXPLODE)) continue;
                Vec3 v = t.vectors.get((int) e[0]);
                if (v != null && (best == null || v.lengthSqr() > best.lengthSqr())) best = v;
            }
        }
        return best;
    }

    public static boolean pending(PData d, int type) {
        PData.Trans t = d.trans;
        synchronized (t) {
            for (long[] e : t.pending) if (e[2] == type && e[3] == 0) return true;
        }
        return false;
    }

    /** Every tick: late pongs end the "both legal" window and are flagged. */
    public static void tick(PData d) {
        PData.Trans t = d.trans;
        double waitMs = Math.max(Cfg.g("max_transaction_wait_ms", 2000), 3 * Math.max(0, t.rtt));
        long cut = System.nanoTime() - (long) (waitMs * 1_000_000L);
        String late = null;
        synchronized (t) {
            for (long[] e : t.pending) {
                if (e[1] > cut) break;
                if (e[3] == 0) {
                    e[3] = 1;
                    late = "pong " + Math.round((System.nanoTime() - e[1]) / 1_000_000.0) + " ms late (type " + e[2] + ")";
                    applied(d, e);
                }
            }
        }
        if (late != null && d.ticks > 100) Flags.flag(d, Check.TRANSACTION_DELAY, late);
    }

    /** Ping used for lag compensation: transaction round trip, capped by max_rewind_ms. */
    public static double rewindMs(PData d) {
        double rtt = d.trans.rtt < 0 ? d.player.connection.latency() : d.trans.rtt;
        return Math.min(rtt, Cfg.g("max_rewind_ms", 400));
    }

    /** Extra reach for real high ping (not spoofed), past the rewind cap. */
    public static double highPingExtra(PData d) {
        double rtt = d.trans.rtt;
        if (rtt < 0) return 0;
        double cap = Cfg.g("max_rewind_ms", 400);
        if (rtt <= cap) return 0;
        int ka = d.player.connection.latency();
        if (Math.abs(ka - rtt) > Math.max(150, rtt * 0.5)) return 0; // keep-alive and transactions disagree: no extra room
        double extra = (rtt - cap) / 100.0 * Cfg.g("high_ping_reach_per_100ms", 0.25);
        return Math.min(extra, Cfg.g("high_ping_max_extra", 1.0));
    }
}
