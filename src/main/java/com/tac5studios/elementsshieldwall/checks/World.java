package com.tac5studios.elementsshieldwall.checks;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.core.Budget;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.net.Transactions;
import com.tac5studios.elementsshieldwall.util.Gear;
import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** World checks: fast break, nuker, block reach, fast place, scaffold, tower, interact through walls, unseen containers. */
public final class World {

    private World() {}

    // =====================================================================
    // breaking
    // =====================================================================

    public static void onAction(ServerPlayer p, ServerboundPlayerActionPacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        Combat.noSwing(d);
        ServerboundPlayerActionPacket.Action a = pk.getAction();
        boolean destroy = a == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                || a == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK
                || a == ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK;
        if (!destroy) return;
        d.combat.digging = a == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK;
        if (!d.combat.digging) d.combat.digEnd = System.currentTimeMillis();
        BlockPos pos = pk.getPos();
        ServerLevel level = p.serverLevel();
        if (d.frozen || d.guardLocked || d.jailed) {
            refuse(p, pos, pk.getSequence(), ci);
            return;
        }
        if (p.isCreative() || p.isSpectator()) return;
        PData.WorldState w = d.world;
        if (!p.getChunkTrackingView().contains(new ChunkPos(pos))) {
            if (Flags.flag(d, Check.BAD_PACKETS, "broke a block in a chunk they don't have")) refuse(p, pos, pk.getSequence(), ci);
            return;
        }
        if (a == ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK) {
            w.breaking = null;
            return;
        }
        // reach
        if (Flags.active(d, Check.BLOCK_REACH)) {
            double dist = blockDist(p, pos);
            double limit = blockLimit(d, p);
            if (dist > limit && Flags.flag(d, Check.BLOCK_REACH, "broke a block " + Text.round(dist, 2) + " away (max " + Text.round(limit, 2) + ")", dist - limit)) {
                refuse(p, pos, pk.getSequence(), ci);
                return;
            }
        }
        BlockState st = level.getBlockState(pos);
        float perTick = st.isAir() ? 1f : st.getDestroyProgress(p, level, pos);
        long now = System.currentTimeMillis();
        if (a == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
            if (w.startsTick != d.ticks) {
                w.startsTick = d.ticks;
                w.startsThisTick = 0;
            }
            w.startsThisTick++;
            if (w.startsThisTick > Cfg.of(Check.NUKER).inum("max_starts_per_tick", 3) && !st.isAir()) {
                if (Flags.flag(d, Check.NUKER, w.startsThisTick + " blocks started in one tick")) {
                    refuse(p, pos, pk.getSequence(), ci);
                    return;
                }
            }
            w.lastStart = now;
            Mining.onStartBreak(d, pos);
            if (perTick >= 1f) {
                if (!countBreak(d, p, pos, pk.getSequence(), ci)) return;
                w.breaking = null;
            } else {
                w.breaking = pos.immutable();
                w.breakStartTick = d.ticks;
                w.breakPerTick = perTick;
                d.extra.put("breakStartMs", now);
            }
            return;
        }
        // STOP_DESTROY_BLOCK
        if (w.breaking == null || !w.breaking.equals(pos)) {
            if (now - w.lastStart > 5000 && Flags.active(d, Check.BAD_PACKETS)) {
                if (Flags.flag(d, Check.BAD_PACKETS, "finished breaking a block it never started")) refuse(p, pos, pk.getSequence(), ci);
            }
            return;
        }
        if (Flags.active(d, Check.FAST_BREAK) && !st.isAir()) {
            int ticks = d.ticks - w.breakStartTick;
            Object startMs = d.extra.get("breakStartMs");
            double realTicks = startMs instanceof Long s ? (now - s) / 50.0 : ticks;
            double used = Math.max(ticks, realTicks);
            double speed = Math.max(perTick, w.breakPerTick);
            double done = speed * (used + 1);
            double min = Cfg.of(Check.FAST_BREAK).num("min_break_percent", 0.9);
            if (done < min) {
                w.breakBuf += min - done;
                if (w.breakBuf > Cfg.of(Check.FAST_BREAK).num("max_buffer", 0.5)) {
                    w.breakBuf = 0;
                    if (Flags.flag(d, Check.FAST_BREAK, "broke " + st.getBlock().getName().getString() + " at " + Math.round(done * 100) + "% of the normal time", min - done)) {
                        w.breaking = null;
                        refuse(p, pos, pk.getSequence(), ci);
                        return;
                    }
                }
            } else {
                w.breakBuf = Math.max(0, w.breakBuf - 0.1);
            }
        }
        w.breaking = null;
        countBreak(d, p, pos, pk.getSequence(), ci);
    }

    /** A block broken by the player's own packets. Returns false when the break was refused. */
    private static boolean countBreak(PData d, ServerPlayer p, BlockPos pos, int seq, CallbackInfo ci) {
        PData.WorldState w = d.world;
        long now = System.currentTimeMillis();
        w.breaks.addLast(now);
        while (!w.breaks.isEmpty() && now - w.breaks.peekFirst() > 1000) w.breaks.pollFirst();
        d.extra.put("packetBreak", pos.immutable());
        int max = Cfg.of(Check.NUKER).inum("max_breaks_per_second", 22);
        if (w.breaks.size() > max && Flags.active(d, Check.NUKER)) {
            if (Flags.flag(d, Check.NUKER, w.breaks.size() + " blocks broken in one second (max " + max + ")", w.breaks.size() - max)) {
                refuse(p, pos, seq, ci);
                return false;
            }
        }
        return true;
    }

    static void refuse(ServerPlayer p, BlockPos pos, int seq, CallbackInfo ci) {
        ci.cancel();
        p.connection.send(new ClientboundBlockUpdatePacket(p.level(), pos));
        for (Direction dir : Direction.values()) p.connection.send(new ClientboundBlockUpdatePacket(p.level(), pos.relative(dir)));
        if (seq >= 0) p.connection.ackBlockChangesUpTo(seq);
    }

    static double blockDist(ServerPlayer p, BlockPos pos) {
        Vec3 eye = p.getEyePosition();
        AABB b = new AABB(pos);
        return eye.distanceTo(Combat.closest(eye, b));
    }

    static double blockLimit(PData d, ServerPlayer p) {
        // the client acts before it sends this tick's move: allow last tick's motion too
        return p.blockInteractionRange() + Cfg.of(Check.BLOCK_REACH).num("buffer", 0.5) + Gear.of(d).blockReach()
                + d.move.prevH + Math.max(0, d.move.prevDy) + Transactions.highPingExtra(d);
    }

    // =====================================================================
    // placing and using blocks
    // =====================================================================

    public static void onUseItemOn(ServerPlayer p, ServerboundUseItemOnPacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        Combat.noSwing(d);
        BlockHitResult hit = pk.getHitResult();
        BlockPos pos = hit.getBlockPos();
        if (d.frozen || d.guardLocked || d.jailed) {
            refuse(p, pos, pk.getSequence(), ci);
            return;
        }
        if (p.isSpectator()) return;
        ServerLevel level = p.serverLevel();
        if (!p.getChunkTrackingView().contains(new ChunkPos(pos))) {
            if (Flags.flag(d, Check.BAD_PACKETS, "used a block in a chunk they don't have")) refuse(p, pos, pk.getSequence(), ci);
            return;
        }
        if (Flags.active(d, Check.BLOCK_REACH) && !p.isCreative()) {
            double dist = blockDist(p, pos);
            double limit = blockLimit(d, p);
            if (dist > limit && Flags.flag(d, Check.BLOCK_REACH, "used a block " + Text.round(dist, 2) + " away (max " + Text.round(limit, 2) + ")", dist - limit)) {
                refuse(p, pos, pk.getSequence(), ci);
                return;
            }
        }
        ItemStack held = p.getItemInHand(pk.getHand());
        boolean placing = held.getItem() instanceof BlockItem;
        Vec3 eye = p.getEyePosition();
        Vec3 loc = hit.getLocation();
        PData.WorldState w = d.world;

        if (placing && !p.isCreative()) {
            // fast place
            if (w.placesTick != d.ticks) {
                w.placesTick = d.ticks;
                w.placesThisTick = 0;
            }
            w.placesThisTick++;
            int max = Cfg.of(Check.FAST_PLACE).inum("max_places_per_tick", 4);
            if (w.placesThisTick > max && Flags.active(d, Check.FAST_PLACE)) {
                if (Flags.flag(d, Check.FAST_PLACE, w.placesThisTick + " blocks placed in one tick")) {
                    refuse(p, pos.relative(hit.getDirection()), pk.getSequence(), ci);
                    return;
                }
            }
            // scaffold: the clicked face must face the eyes, and be in front of them
            if (Flags.active(d, Check.SCAFFOLD)) {
                Vec3 n = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
                double side = eye.subtract(loc).dot(n);
                double tol = Cfg.of(Check.SCAFFOLD).num("face_buffer", 0.05) + d.move.prevH + Math.abs(d.move.prevDy);
                Vec3 look = p.getLookAngle();
                Vec3 toHit = loc.subtract(eye);
                double angle = toHit.lengthSqr() < 1e-6 ? 0 : Math.toDegrees(Math.acos(Mth.clamp(look.dot(toHit.normalize()), -1, 1)));
                String why = null;
                if (side < -tol) why = "placed on a face pointing away from them";
                else if (angle > Cfg.of(Check.SCAFFOLD).num("max_angle", 100) && toHit.length() > 1.2) why = "placed " + Math.round(angle) + " degrees from where they look";
                if (why != null) {
                    w.scaffoldBuf += 1;
                    if (w.scaffoldBuf >= Cfg.of(Check.SCAFFOLD).num("times", 2)) {
                        w.scaffoldBuf = 0;
                        if (Flags.flag(d, Check.SCAFFOLD, why)) {
                            refuse(p, pos.relative(hit.getDirection()), pk.getSequence(), ci);
                            return;
                        }
                    }
                } else {
                    w.scaffoldBuf = Math.max(0, w.scaffoldBuf - 0.2);
                }
            }
            tower(d, p, pos.relative(hit.getDirection()));
        }

        // containers: interact through walls and unseen containers (weak)
        BlockState st = level.getBlockState(pos);
        if (!p.isCreative() && st.getMenuProvider(level, pos) != null && !p.isShiftKeyDown()) {
            if (Flags.active(d, Check.INTERACT_THROUGH_WALLS) && !Budget.shed("weak") && Budget.ray()) {
                BlockHitResult r = level.clip(new ClipContext(eye, loc, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
                if (r.getType() == HitResult.Type.BLOCK && !r.getBlockPos().equals(pos) && eye.distanceToSqr(r.getLocation()) < eye.distanceToSqr(loc) - 0.05) {
                    Flags.flag(d, Check.INTERACT_THROUGH_WALLS, "opened " + st.getBlock().getName().getString() + " through " + level.getBlockState(r.getBlockPos()).getBlock().getName().getString());
                }
            }
            if (Flags.active(d, Check.UNSEEN_CONTAINER) && !Budget.shed("unseen_container")) unseen(d, p, level, pos, st);
        }
    }

    private static void unseen(PData d, ServerPlayer p, ServerLevel level, BlockPos pos, BlockState st) {
        Vec3 c = Vec3.atCenterOf(pos);
        int tested = 0;
        for (Vec3 from : d.world.seenFrom) {
            if (from.distanceToSqr(c) > 64 * 64) continue;
            if (tested++ > 20 || !Budget.ray()) return; // out of budget: don't guess
            BlockHitResult r = level.clip(new ClipContext(from, c, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, p));
            if (r.getType() == HitResult.Type.MISS || r.getBlockPos().equals(pos)) return;
            // next to a block broken a moment ago counts as seen
            if (r.getBlockPos().distManhattan(pos) <= 1) return;
        }
        if (tested >= 5) Flags.flag(d, Check.UNSEEN_CONTAINER, "opened " + st.getBlock().getName().getString() + " they could not have seen");
    }

    /** Going up faster than jumping allows while placing under themselves. */
    private static void tower(PData d, ServerPlayer p, BlockPos placed) {
        if (!Flags.active(d, Check.TOWER)) return;
        BlockPos feet = BlockPos.containing(p.getX(), p.getY() - 0.5, p.getZ());
        if (!placed.equals(feet) && !placed.equals(feet.below())) return;
        PData.WorldState w = d.world;
        w.towerPlaces.addLast(new double[]{d.ticks, placed.getY()});
        while (!w.towerPlaces.isEmpty() && d.ticks - w.towerPlaces.peekFirst()[0] > 20) w.towerPlaces.pollFirst();
        if (w.towerPlaces.size() < 4) return;
        double rise = w.towerPlaces.peekLast()[1] - w.towerPlaces.peekFirst()[1];
        double span = Math.max(1, w.towerPlaces.peekLast()[0] - w.towerPlaces.peekFirst()[0]);
        double allowed = towerRate(p) * span / 20.0 + 1.5;
        if (rise > allowed) {
            w.towerPlaces.clear();
            Flags.flag(d, Check.TOWER, "built up " + (int) rise + " blocks in " + (int) span + " ticks (max " + Text.round(allowed, 1) + ")", rise - allowed);
        }
    }

    /** Blocks per 20 ticks a vanilla jump can tower (simulated from the jump power and gravity). */
    private static double towerRate(ServerPlayer p) {
        double vy = p.getAttributeValue(Attributes.JUMP_STRENGTH) + p.getJumpBoostPower();
        double g = p.getGravity();
        double y = 0, apex = 0;
        int t = 0;
        while (t < 200) {
            y += vy;
            vy = (vy - g) * 0.98;
            t++;
            apex = Math.max(apex, y);
            if (vy < 0 && y <= Math.floor(apex)) break;
        }
        double blocks = Math.max(1, Math.floor(apex));
        return blocks * 20.0 / Math.max(1, t);
    }

    // =====================================================================
    // using items
    // =====================================================================

    public static void onUseItem(ServerPlayer p, ServerboundUseItemPacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        Combat.noSwing(d);
        if (d.frozen || d.guardLocked || d.jailed) {
            ci.cancel();
            return;
        }
        ItemStack st = p.getItemInHand(pk.getHand());
        if (st.isEmpty() && !p.isCreative() && Flags.active(d, Check.BAD_PACKETS)) {
            d.extra.merge("emptyUse", 1, (a, b) -> (Integer) a + 1);
            if ((Integer) d.extra.get("emptyUse") >= 3) {
                d.extra.put("emptyUse", 0);
                Flags.flag(d, Check.BAD_PACKETS, "used an item with an empty hand");
            }
            return;
        }
        if (st.is(Items.FIREWORK_ROCKET) && p.isFallFlying()) Movement.onFirework(d);
    }

    /** Every 20 ticks: remember where the player stood (for unseen containers). */
    public static void rememberSpot(PData d) {
        if (d.player == null) return;
        d.world.seenFrom.addFirst(d.player.getEyePosition());
        int keep = Math.max(1, Cfg.CHECKS.num("unseen_container.seen_window_seconds", 60));
        while (d.world.seenFrom.size() > keep) d.world.seenFrom.pollLast();
    }
}
