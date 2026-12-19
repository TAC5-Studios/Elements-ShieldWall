package com.tac5studios.elementsshieldwall.checks;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.core.Budget;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.mixin.ChunkMapAccessor;
import com.tac5studios.elementsshieldwall.net.Transactions;
import com.tac5studios.elementsshieldwall.util.Gear;
import com.tac5studios.elementsshieldwall.util.ShieldTracked;
import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/** Combat checks: reach, hitbox, kill aura patterns, auto-clicker, auto-block, criticals, aim, hit through walls, auto-totem. */
@SuppressWarnings("resource") // Level is only read, never owned
public final class Combat {

    private Combat() {}

    // =====================================================================
    // attacks and entity use
    // =====================================================================

    public static void onInteract(ServerPlayer p, ServerboundInteractPacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        noSwing(d);
        ServerLevel level = p.serverLevel();
        Entity target = pk.getTarget(level);
        boolean[] attack = {false};
        pk.dispatch(new ServerboundInteractPacket.Handler() {
            @Override
            public void onInteraction(@javax.annotation.Nonnull InteractionHand hand) {
            }

            @Override
            public void onInteraction(@javax.annotation.Nonnull InteractionHand hand, @javax.annotation.Nonnull Vec3 at) {
            }

            @Override
            public void onAttack() {
                attack[0] = true;
                d.combat.digging = false; // hitting an entity ends any dig, so its swings count as clicks again
                d.combat.digEnd = 0;
            }
        });
        if (d.frozen || d.guardLocked || d.jailed) {
            ci.cancel();
            return;
        }
        if (target == null) return;
        if (target == p) {
            if (Flags.flag(d, Check.BAD_PACKETS, "used or attacked themselves")) ci.cancel();
            return;
        }
        if (!(target instanceof PartEntity<?>) && !tracked(p, target)) {
            if (Flags.flag(d, Check.BAD_PACKETS, "used an entity they were never sent (" + target.getType().getDescriptionId() + ")")) ci.cancel();
            return;
        }
        if (!attack[0]) return;

        PData.Combat c = d.combat;
        c.lastCombat = System.currentTimeMillis();
        // two different targets with no turn between them: the crosshair can't do that
        if (c.attacksSinceMove > 0 && c.lastTarget != target.getId() && Flags.active(d, Check.KILL_AURA)) {
            if (Flags.flag(d, Check.KILL_AURA, "hit two targets without turning")) {
                ci.cancel();
                return;
            }
        }
        c.attacksSinceMove++;
        c.lastTarget = target.getId();
        c.attackNoSwing = true;

        if (p.isUsingItem() && p.getTicksUsingItem() >= 3 && Flags.active(d, Check.AUTO_BLOCK)) {
            if (Flags.flag(d, Check.AUTO_BLOCK, "attacked while using " + p.getUseItem().getHoverName().getString())) {
                ci.cancel();
                return;
            }
        }

        if (Flags.active(d, Check.REACH)) {
            double dist = reach(d, p, target);
            double limit = p.entityInteractionRange() + Cfg.of(Check.REACH).num("buffer", 0.1) + Gear.of(d).reach()
                    + Transactions.highPingExtra(d);
            if (dist > limit) {
                if (Flags.flag(d, Check.REACH, "hit from " + Text.round(dist, 2) + " blocks (max " + Text.round(limit, 2) + ")"
                        + (Transactions.highPingExtra(d) > 0 ? " high ping" : ""), dist - limit)) {
                    ci.cancel();
                    return;
                }
            }
        }

        if (Flags.active(d, Check.CRITICALS) && p.fallDistance > 0 && !p.onGround() && !p.onClimbable() && !p.isInWater()) {
            double apex = d.move.apexY - d.move.groundY;
            AABB head = p.getBoundingBox().move(0, 0.5, 0);
            boolean ceiling = !level.noCollision(p, head);
            if (apex < Cfg.of(Check.CRITICALS).num("min_height", 0.3) && !ceiling && Movement.solidBelow(level, p, p.getBoundingBox().move(0, -0.25, 0))) {
                if (Flags.flag(d, Check.CRITICALS, "critical hit from a " + Text.round(apex, 3) + " block hop")) p.fallDistance = 0;
            }
        }

        c.pendingTarget = target.getId();
        c.pendingTick = d.ticks;
        c.pendYaw = p.getYRot();
        c.pendPitch = p.getXRot();

        if (Flags.active(d, Check.HIT_THROUGH_WALLS) && Budget.ray()) {
            Vec3 eye = p.getEyePosition();
            AABB box = target.getBoundingBox();
            Vec3[] pts = {box.getCenter(), new Vec3(box.getCenter().x, box.maxY - 0.05, box.getCenter().z), closest(eye, box)};
            boolean clear = false;
            for (Vec3 pt : pts) {
                var hit = level.clip(new ClipContext(eye, pt, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
                if (hit.getType() == HitResult.Type.MISS) {
                    clear = true;
                    break;
                }
            }
            if (!clear) {
                c.wallsBuf += 1;
                if (c.wallsBuf >= 3) {
                    c.wallsBuf = 0;
                    Flags.flag(d, Check.HIT_THROUGH_WALLS, "hit " + target.getType().getDescriptionId() + " behind blocks");
                }
            } else {
                c.wallsBuf = Math.max(0, c.wallsBuf - 0.25);
            }
        }
    }

    /** Was this entity ever sent to the player's client? */
    private static boolean tracked(ServerPlayer p, Entity target) {
        Object te = ((ChunkMapAccessor) p.serverLevel().getChunkSource().chunkMap).shieldwall$entityMap().get(target.getId());
        if (te instanceof ShieldTracked st) return st.shieldwall$sees(p);
        return true;
    }

    /** Closest distance from the attacker's eyes to the target's hitbox, rewound by the attacker's ping. */
    static double reach(PData d, ServerPlayer p, Entity target) {
        List<Vec3> eyes = new ArrayList<>();
        eyes.add(p.getEyePosition());
        int k = d.hist.at(0);
        if (k >= 0) eyes.add(new Vec3(d.hist.x[k], d.hist.y[k] + p.getEyeHeight(), d.hist.z[k]));
        List<AABB> boxes = new ArrayList<>();
        double pick = target.getPickRadius();
        int back = (int) Math.round(Transactions.rewindMs(d) / 50.0);
        PData td = target instanceof ServerPlayer tp ? PData.get(tp) : null;
        if (td != null && td.hist.size() > 0) {
            for (int b = Math.max(0, back - 1); b <= back + 4; b++) {
                int i = td.hist.at(b);
                if (i < 0) break;
                double hw = td.hist.w[i] / 2;
                boxes.add(new AABB(td.hist.x[i] - hw, td.hist.y[i], td.hist.z[i] - hw, td.hist.x[i] + hw, td.hist.y[i] + td.hist.h[i], td.hist.z[i] + hw).inflate(pick));
            }
            boxes.add(target.getBoundingBox().inflate(pick));
        } else {
            AABB now = target.getBoundingBox().inflate(pick);
            boxes.add(now);
            boxes.add(now.move(target.xo - target.getX(), target.yo - target.getY(), target.zo - target.getZ()));
            double moved = new Vec3(target.getX() - target.xo, target.getY() - target.yo, target.getZ() - target.zo).length();
            boxes.add(now.inflate(moved * (back + 3)));
        }
        double best = Double.MAX_VALUE;
        for (Vec3 e : eyes) for (AABB b : boxes) best = Math.min(best, e.distanceTo(closest(e, b)));
        return best;
    }

    static Vec3 closest(Vec3 p, AABB b) {
        return new Vec3(Mth.clamp(p.x, b.minX, b.maxX), Mth.clamp(p.y, b.minY, b.maxY), Mth.clamp(p.z, b.minZ, b.maxZ));
    }

    // =====================================================================
    // swings, clicks and the next move packet
    // =====================================================================

    public static void onSwing(ServerPlayer p, ServerboundSwingPacket pk) {
        PData d = PData.get(p);
        if (d == null) return;
        PData.Combat c = d.combat;
        c.attackNoSwing = false;
        if (pk.getHand() != InteractionHand.MAIN_HAND) return;
        long now = System.currentTimeMillis();
        if (c.digging || now - c.digEnd < 150) return; // mining swings, not clicks
        c.clicks.addLast(now);
        while (c.clicks.size() > 40) c.clicks.pollFirst();
        if (!Flags.active(d, Check.AUTO_CLICKER)) return;
        int inSecond = 0;
        for (long t : c.clicks) if (now - t <= 1000) inSecond++;
        int max = Cfg.of(Check.AUTO_CLICKER).inum("max_cps", 20) + Gear.of(d).cps();
        if (inSecond > max) {
            c.clicks.clear();
            Flags.flag(d, Check.AUTO_CLICKER, inSecond + " clicks in one second (max " + max + ")", inSecond - max);
            return;
        }
        // too even: very low spread over 20+ clicks while clicking fast
        if (c.clicks.size() >= 21 && now - c.lastCombat < 3000) {
            Long[] t = c.clicks.toArray(new Long[0]);
            int n = Math.min(20, t.length - 1);
            double sum = 0, sq = 0;
            for (int i = t.length - n; i < t.length; i++) {
                double gap = t[i] - t[i - 1];
                sum += gap;
                sq += gap * gap;
            }
            double mean = sum / n;
            double sd = Math.sqrt(Math.max(0, sq / n - mean * mean));
            if (mean < 150 && sd < Cfg.of(Check.AUTO_CLICKER).num("min_spread_ms", 4)) {
                c.clicks.clear();
                Flags.flag(d, Check.AUTO_CLICKER, "clicks " + Math.round(mean) + " ms apart with only " + Text.round(sd, 1) + " ms spread");
            }
        }
    }

    /** An attack must be followed by its swing: the vanilla client always sends both together. */
    public static void noSwing(PData d) {
        PData.Combat c = d.combat;
        if (c.attackNoSwing) {
            c.attackNoSwing = false;
            Flags.flag(d, Check.KILL_AURA, "attacked without swinging");
        }
    }

    /** Next move packet: the rotation the attack was really aimed with is known now. */
    public static void onMovePacket(PData d) {
        PData.Combat c = d.combat;
        noSwing(d);
        c.attacksSinceMove = 0;
        if (c.pendingTarget == Integer.MIN_VALUE || d.player == null) return;
        int id = c.pendingTarget;
        c.pendingTarget = Integer.MIN_VALUE;
        if (d.ticks - c.pendingTick > 3 || !Flags.active(d, Check.HITBOX)) return;
        ServerPlayer p = d.player;
        Entity target = p.serverLevel().getEntity(id);
        if (target == null) return;
        double range = p.entityInteractionRange() + 3;
        double expand = Cfg.of(Check.HITBOX).num("expand", 0.4) + Transactions.highPingExtra(d);
        List<AABB> boxes = new ArrayList<>();
        boxes.add(target.getBoundingBox().inflate(expand));
        boxes.add(target.getBoundingBox().move(target.xo - target.getX(), target.yo - target.getY(), target.zo - target.getZ()).inflate(expand));
        PData td = target instanceof ServerPlayer tp ? PData.get(tp) : null;
        if (td != null) {
            int back = (int) Math.round(Transactions.rewindMs(d) / 50.0);
            for (int b = Math.max(0, back - 1); b <= back + 4; b++) {
                int i = td.hist.at(b);
                if (i < 0) break;
                double hw = td.hist.w[i] / 2;
                boxes.add(new AABB(td.hist.x[i] - hw, td.hist.y[i], td.hist.z[i] - hw, td.hist.x[i] + hw, td.hist.y[i] + td.hist.h[i], td.hist.z[i] + hw).inflate(expand));
            }
        }
        float[][] rots = {{p.getYRot(), p.getXRot()}, {c.pendYaw, c.pendPitch}, {c.lastYaw, c.lastPitch}};
        Vec3 eye = p.getEyePosition();
        double bestAngle = 180;
        for (float[] r : rots) {
            Vec3 look = Vec3.directionFromRotation(r[1], r[0]);
            Vec3 end = eye.add(look.scale(range));
            for (AABB b : boxes) {
                if (b.contains(eye) || b.clip(eye, end).isPresent()) return;
                Vec3 to = b.getCenter().subtract(eye).normalize();
                bestAngle = Math.min(bestAngle, Math.toDegrees(Math.acos(Mth.clamp(look.dot(to), -1, 1))));
            }
        }
        c.hitboxBuf += 1;
        if (c.hitboxBuf >= Cfg.of(Check.HITBOX).num("times", 2)) {
            c.hitboxBuf = 0;
            Flags.flag(d, Check.HITBOX, "hit while looking " + Math.round(bestAngle) + " degrees away from the target", bestAngle);
        }
    }

    // =====================================================================
    // aim: vanilla mouse turns move in sensitivity-sized steps
    // =====================================================================

    public static void onRotation(PData d, float yaw, float pitch) {
        PData.Combat c = d.combat;
        float dp = Math.abs(pitch - c.lastPitch);
        c.lastYaw = yaw;
        c.lastPitch = pitch;
        if (dp <= 0 || dp > 20 || Math.abs(pitch) > 89) return;
        c.pitchDeltas[c.pdHead] = dp;
        c.pdHead = (c.pdHead + 1) % c.pitchDeltas.length;
        if (c.pdSize < c.pitchDeltas.length) c.pdSize++;
        if (c.pdSize < 40 || c.pdHead % 20 != 0) return;
        boolean combat = System.currentTimeMillis() - c.lastCombat < 3000;
        double g = gcd(c);
        boolean noStep = g < Cfg.of(Check.AIM).num("min_step", 0.009);
        if (!combat) {
            if (noStep) c.noStepIdle++;
            else c.noStepIdle = Math.max(0, c.noStepIdle - 1);
            return;
        }
        if (!noStep) {
            c.noStepCombat = Math.max(0, c.noStepCombat - 1);
            return;
        }
        // smooth camera, trackpads and zoom mods have no step outside fights too: never flag those
        if (c.noStepIdle > 0) return;
        c.noStepCombat++;
        if (c.noStepCombat >= Cfg.of(Check.AIM).inum("times", 3)) {
            c.noStepCombat = 0;
            Flags.flag(d, Check.AIM, "turns in fights fit no mouse step (" + Text.round(g, 5) + ")");
        }
    }

    private static double gcd(PData.Combat c) {
        double g = 0;
        for (int i = 0; i < c.pdSize; i++) {
            double v = c.pitchDeltas[i];
            g = g == 0 ? v : fgcd(g, v);
            if (g < 1e-4) return g;
        }
        return g;
    }

    private static double fgcd(double a, double b) {
        if (a < b) {
            double t = a;
            a = b;
            b = t;
        }
        int guard = 0;
        while (b > 1e-4 && guard++ < 64) {
            double r = a - Math.floor(a / b) * b;
            a = b;
            b = r;
        }
        return a;
    }

    // =====================================================================
    // auto-totem
    // =====================================================================

    public static void afterAction(ServerPlayer p, ServerboundPlayerActionPacket pk) {
        if (pk.getAction() == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) totemCheck(p);
    }

    public static void onTotemUsed(ServerPlayer p) {
        PData d = PData.get(p);
        if (d != null) d.combat.totemUsedAt = System.currentTimeMillis();
    }

    public static void totemCheck(ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null || !p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) return;
        PData.Combat c = d.combat;
        long now = System.currentTimeMillis();
        long since = now - c.totemUsedAt;
        if (c.totemUsedAt == 0 || since > 1000) return;
        c.totemUsedAt = 0;
        if (since >= Cfg.of(Check.AUTO_TOTEM).num("min_swap_ms", 100)) return;
        if (now - c.firstFastSwap > 600_000) {
            c.firstFastSwap = now;
            c.fastSwaps = 0;
        }
        c.fastSwaps++;
        if (c.fastSwaps >= Cfg.of(Check.AUTO_TOTEM).inum("times", 3)) {
            c.fastSwaps = 0;
            Flags.flag(d, Check.AUTO_TOTEM, "new totem in the offhand " + since + " ms after the last one popped, again and again");
        }
    }
}
