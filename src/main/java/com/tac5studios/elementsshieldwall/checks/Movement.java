package com.tac5studios.elementsshieldwall.checks;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.core.Lag;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.mixin.EntityInvoker;
import com.tac5studios.elementsshieldwall.mixin.ServerGamePacketListenerAccessor;
import com.tac5studios.elementsshieldwall.net.Transactions;
import com.tac5studios.elementsshieldwall.util.Gear;
import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.HoneyBlock;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.SlimeBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.WebBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashSet;
import java.util.Set;

/**
 * Movement checks. Every limit is worked out from the previous tick's motion, the block underneath
 * and the player's own attributes, so speed and jump boosts from any mod or effect are already included.
 */
public final class Movement {

    private static final int FLUID = 1, WEB = 2, BUBBLE = 4, HONEY = 8, PISTON = 16, POWDER = 32;
    private static Set<String> movingTypes = Set.of();

    private Movement() {}

    public static void reload() {
        movingTypes = new HashSet<>(Cfg.EXEMPT.strings("moving_entities"));
    }

    // =====================================================================
    // player movement
    // =====================================================================

    public static void onMove(ServerGamePacketListenerImpl self, ServerPlayer p, ServerboundMovePlayerPacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        PData.Move m = d.move;
        ServerGamePacketListenerAccessor acc = (ServerGamePacketListenerAccessor) self;
        m.awaitingBefore = acc.shieldwall$awaitingTeleport();
        m.wasAwaiting = acc.shieldwall$awaitingPosition() != null;
        m.ourSetback = false;

        Packets.onMovePacket(d, pk);
        if (!d.frozen && !d.guardLocked) timer(d);

        if (pk.hasRotation()) {
            float pitch = pk.getXRot(0);
            if (Math.abs(pitch) > 90.001f && Flags.flag(d, Check.BAD_PACKETS, "pitch " + Text.round(pitch, 2))) {
                ci.cancel();
                return;
            }
            Combat.onRotation(d, pk.getYRot(p.getYRot()), pitch);
        }
        Combat.onMovePacket(d);

        if (d.frozen || d.guardLocked) {
            Object at = d.extra.get("freezeAt");
            Vec3 spot = at instanceof Vec3 v ? v : p.position();
            if (pk.hasPosition() && spot.distanceToSqr(pk.getX(0), pk.getY(0), pk.getZ(0)) > 0.01) {
                p.connection.teleport(spot.x, spot.y, spot.z, p.getYRot(), p.getXRot());
                ci.cancel();
            }
            return;
        }

        if (acc.shieldwall$awaitingPosition() != null || acc.shieldwall$tickCount() == 0) return;
        if (p.wonGame || p.isSleeping() || p.isDeadOrDying() || p.isChangingDimension()) {
            m.init = false;
            return;
        }
        if (Double.isNaN(pk.getX(0)) || Double.isInfinite(pk.getX(0))) return; // vanilla kicks for these

        double fx = p.getX(), fy = p.getY(), fz = p.getZ();
        double tx = pk.hasPosition() ? pk.getX(fx) : fx, ty = pk.hasPosition() ? pk.getY(fy) : fy, tz = pk.hasPosition() ? pk.getZ(fz) : fz;
        double dx = tx - fx, dy = ty - fy, dz = tz - fz;
        double hd = Math.sqrt(dx * dx + dz * dz);
        boolean claimGround = pk.isOnGround();

        if (!m.init) {
            baseline(d, tx, ty, tz, hd, dy, claimGround);
            m.init = true;
            return;
        }
        if (m.skip > 0) {
            m.skip--;
            baseline(d, tx, ty, tz, hd, dy, claimGround);
            return;
        }
        boolean exempt = p.isSpectator() || p.isCreative() || p.isPassenger() || p.isAutoSpinAttack()
                || d.ticks < d.graceUntil || d.ticks < d.rideGraceUntil || !Flags.active(d, Check.SPEED) && !Flags.active(d, Check.FLY);
        if (p.isPassenger()) d.rideGraceUntil = d.ticks + Cfg.gi("ride_grace_ticks", 10);
        if (exempt) {
            baseline(d, tx, ty, tz, hd, dy, claimGround);
            return;
        }
        if (p.isFallFlying()) {
            elytra(d, dx, dy, dz, hd, ci);
            baseline(d, tx, ty, tz, hd, dy, claimGround);
            return;
        }
        m.elytraEnergy = Double.NaN;

        ServerLevel level = p.serverLevel();
        AABB from = p.getDimensions(p.getPose()).makeBoundingBox(fx, fy, fz);
        AABB to = p.getDimensions(p.getPose()).makeBoundingBox(tx, ty, tz);
        int env = env(level, from.minmax(to).inflate(0.3));
        if ((env & PISTON) != 0) m.pistonTick = d.ticks;
        boolean fluid = (env & FLUID) != 0;
        boolean stuck = (env & (WEB | BUBBLE | HONEY | POWDER)) != 0;
        boolean climbFrom = climbable(level, p, fx, fy, fz), climbTo = climbable(level, p, tx, ty, tz);
        boolean climb = climbFrom || climbTo;
        boolean serverGroundFrom = solidBelow(level, p, from);
        boolean serverGroundTo = solidBelow(level, p, to);
        Gear.Bonus gear = Gear.of(d);

        // ---------- velocity from the server (knockback, launches, explosions) ----------
        Vec3 pendingVel = Transactions.pendingVelocity(d);
        Vec3 kb = m.kb;
        double velH = 0, velUp = 0;
        if (pendingVel != null) {
            velH = Math.max(velH, pendingVel.horizontalDistance());
            velUp = Math.max(velUp, pendingVel.y);
        }
        if (kb != null && m.kbMoves < 3) {
            velH = Math.max(velH, kb.horizontalDistance());
            velUp = Math.max(velUp, kb.y);
        }
        if (d.ticks - m.lastVelTick <= 1 && pendingVel == null && kb == null) {
            velH = 1.0;
            velUp = 1.0;
        }
        boolean flying = p.getAbilities().flying;
        boolean recentlyMoved = d.ticks - m.pistonTick < 10 || d.ticks - m.teleportTick < 3;

        String violation = null;
        Check vCheck = null;
        double vAmount = 0;

        // ---------- horizontal ----------
        double attr = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
        double speedNow = p.isSprinting() ? attr : attr * 1.3;
        Object prevAttr = d.extra.get("attrMax");
        Object prevAttrAt = d.extra.get("attrMaxAt");
        double attrSpeed = speedNow;
        if (prevAttr instanceof Double pa && prevAttrAt instanceof Integer at && d.ticks - at < 40 && pa > attrSpeed) attrSpeed = pa;
        if (!(prevAttr instanceof Double pa2) || speedNow >= pa2 || !(prevAttrAt instanceof Integer at2) || d.ticks - at2 >= 40) {
            d.extra.put("attrMax", speedNow);
            d.extra.put("attrMaxAt", d.ticks);
        }
        if (Transactions.pending(d, Transactions.ATTRIBUTES) || Transactions.pending(d, Transactions.EFFECT)) attrSpeed *= 1.5;
        double[] fr = friction(level, p, fx, fy, fz);
        double fricMin = fr[0], fricMax = fr[1];
        double speedFactor = Math.max(1.0, ((EntityInvoker) p).shieldwall$blockSpeedFactor());
        double carry = (m.groundStart2 ? m.carryFric * 0.91 : 0.91) * m.prevSlipCarry;
        double aGround = attrSpeed * 0.21600002 / (fricMin * fricMin * fricMin);
        double aAir = flying ? p.getAbilities().getFlyingSpeed() * 2.0 : 0.026;
        boolean groundStart = m.lastClientGround;
        double accel = groundStart ? Math.max(aGround, aAir) : aAir;
        boolean jumpTick = groundStart && dy > 1e-4;
        double sprintJump = jumpTick && (p.isSprinting() || d.ticks - m.sprintStartTick < 20) ? 0.2 : 0;
        double allowed = m.prevH * carry + accel + sprintJump;
        if (fluid) allowed = Math.max(allowed, m.prevH * 0.96 + Math.max(0.04, attrSpeed) + 0.04);
        allowed += velH;
        allowed *= gear.speedMul();
        allowed += Cfg.of(Check.SPEED).num("buffer", 0.003);

        // no-slow: the same model with the input slowed the way the vanilla client slows it
        double slowMul = 1;
        String slowWhy = null;
        if (p.isUsingItem() && p.getTicksUsingItem() >= 4) {
            slowMul = 0.2;
            slowWhy = "using an item";
        } else if ((p.isCrouching() || p.isVisuallyCrawling()) && m.sneakTicks >= 4 && !flying) {
            slowMul = Math.max(0.3, p.getAttributeValue(Attributes.SNEAKING_SPEED));
            slowWhy = "sneaking";
        }
        m.usingTicks = p.isUsingItem() ? m.usingTicks + 1 : 0;
        m.sneakTicks = p.isCrouching() ? m.sneakTicks + 1 : 0;

        double excess = hd - allowed;
        if (excess > 0 && !Gear.skips(d, "speed")) {
            m.speedBuf += excess;
            if (excess > 0.3 || m.speedBuf > Cfg.of(Check.SPEED).num("max_buffer", 0.12)) {
                if (!lazyExempt(d, level, to)) {
                    violation = "moved " + Text.round(hd, 3) + " b/t, allowed " + Text.round(allowed, 3);
                    vCheck = Check.SPEED;
                    vAmount = excess;
                }
                m.speedBuf = 0;
            }
        } else {
            m.speedBuf = Math.max(0, m.speedBuf - 0.002);
            if (slowWhy != null && !fluid && !stuck && velH == 0 && !climb) {
                double slowAllowed = m.prevH * carry + accel * slowMul + sprintJump + Cfg.of(Check.NO_SLOW).num("buffer", 0.01);
                double se = hd - slowAllowed * gear.speedMul();
                if (se > 0) {
                    m.slowBuf += se;
                    if (m.slowBuf > Cfg.of(Check.NO_SLOW).num("max_buffer", 0.15) && !lazyExempt(d, level, to)) {
                        violation = "moved " + Text.round(hd, 3) + " b/t while " + slowWhy + ", allowed " + Text.round(slowAllowed, 3);
                        vCheck = Check.NO_SLOW;
                        vAmount = se;
                        m.slowBuf = 0;
                    }
                } else {
                    m.slowBuf = Math.max(0, m.slowBuf - 0.005);
                }
            }
        }

        // ---------- vertical ----------
        if (!flying && !recentlyMoved && vCheck == null) {
            double g = p.getGravity();
            MobEffectInstance slowFall = p.getEffect(MobEffects.SLOW_FALLING);
            if (slowFall != null && m.prevDy <= 0) g = Math.min(g, 0.01);
            double expected = (m.prevDy - g) * 0.98;
            MobEffectInstance lev = p.getEffect(MobEffects.LEVITATION);
            if (lev != null) expected = Math.max(expected, (m.prevDy + (0.05 * (lev.getAmplifier() + 1) - m.prevDy) * 0.2) * 0.98);
            if (slowFall != null) expected = Math.max(expected, (m.prevDy - 0.01) * 0.98);
            if (Transactions.pending(d, Transactions.EFFECT)) expected = Math.max(expected, Math.max(m.prevDy, 0.1));
            double jump = p.getAttributeValue(Attributes.JUMP_STRENGTH) + p.getJumpBoostPower() + gear.jump();
            double step = p.maxUpStep() + gear.step();
            // within one tick's fall of the ground counts too (a landing and a jump can arrive merged)
            boolean ground = groundStart || serverGroundFrom
                    || m.prevDy < 0 && !level.noCollision(p, from.move(0, m.prevDy - 0.06, 0).deflate(1e-4, 0, 1e-4));
            double maxUp = expected;
            if (ground) maxUp = Math.max(maxUp, Math.max(jump, step));
            if (climb) maxUp = Math.max(maxUp, ground ? jump : 0.2);
            if (fluid) maxUp = Math.max(maxUp, Math.max(0.46, m.prevDy + 0.08));
            if (bouncy(level, fx, fy, fz) || bouncy(level, tx, ty, tz) || m.bounceTicks > 0) maxUp = Math.max(maxUp, m.lastFallSpeed + jump + 0.1);
            if (velUp > 0) maxUp = Math.max(maxUp, velUp + jump);
            maxUp += Cfg.of(Check.FLY).num("buffer", 0.005);
            // landing: the ground stops the fall, so the move ends short of the prediction
            boolean landed = serverGroundTo && dy <= 1e-9;
            boolean skipVertical = landed || stuck || Gear.skips(d, "fly") || (fluid && dy < 0.6);
            if (!skipVertical && dy > maxUp) {
                double over = dy - maxUp;
                // one odd packet isn't enough unless it's far off: two within a second, or one over 0.6
                m.flyBuf += 1;
                // jumps and steps start from a known speed: one is enough
                if ((over > 0.6 || ground && over > 0.05 || m.flyBuf >= Cfg.of(Check.FLY).num("max_buffer", 2)) && !lazyExempt(d, level, to)) {
                    Check c;
                    if (ground) c = claimGround ? Check.STEP : Check.JUMP;
                    else if (climb) c = Check.FAST_CLIMB;
                    else if (wallContact(level, p, to)) c = Check.WALL_CLIMB;
                    else c = Check.FLY;
                    violation = (dy > 0 ? "rose " : "fell only ") + Text.round(Math.abs(dy), 3) + " (allowed " + Text.round(maxUp, 3) + ")"
                            + (ground ? " from the ground" : " in the air");
                    vCheck = c;
                    vAmount = over;
                    m.flyBuf = 0;
                }
            } else {
                m.flyBuf = Math.max(0, m.flyBuf - 0.05);
            }
            // fast climb: ladders and vines cap climbing at 0.2 a tick
            if (vCheck == null && climb && !ground && !fluid && dy > 0.2 + 0.015 && velUp == 0 && Flags.active(d, Check.FAST_CLIMB)) {
                m.climbBuf += dy - 0.2;
                if (m.climbBuf > 0.1) {
                    violation = "climbed " + Text.round(dy, 3) + " in one tick";
                    vCheck = Check.FAST_CLIMB;
                    vAmount = dy - 0.2;
                    m.climbBuf = 0;
                }
            } else {
                m.climbBuf = Math.max(0, m.climbBuf - 0.01);
            }
            if (vCheck != null || dy > maxUp) m.prevDy = Math.min(dy, maxUp);
            else m.prevDy = dy;
            if (dy < 0) m.lastFallSpeed = Math.max(m.lastFallSpeed * 0.9, -dy);
            m.bounceTicks = (bouncy(level, tx, ty, tz) && claimGround) ? 3 : Math.max(0, m.bounceTicks - 1);
        } else {
            m.prevDy = dy;
        }

        // ---------- ground spoof / no-fall ----------
        boolean blockFresh = Transactions.pending(d, Transactions.BLOCK) || d.ticks - d.trans.blockPongTick < 5;
        if (claimGround && !serverGroundTo && !fluid && !stuck && !climb && !blockFresh && !recentlyMoved && Flags.active(d, Check.GROUND_SPOOF)) {
            m.groundBuf += 1;
            if (m.groundBuf >= Cfg.of(Check.GROUND_SPOOF).num("ticks", 3) && !lazyExempt(d, level, to)) {
                m.spoofedThisFall = true;
                m.groundBuf = 0;
                if (vCheck == null) {
                    violation = "said it was on the ground " + Text.round(heightAbove(level, p, to), 2) + " blocks up";
                    vCheck = Check.GROUND_SPOOF;
                    vAmount = 1;
                }
            }
        } else {
            m.groundBuf = Math.max(0, m.groundBuf - 0.25);
        }
        fallTracking(d, p, dy, serverGroundTo, fluid || climb || stuck);

        // ---------- jesus ----------
        if (hd > 0.05 && Math.abs(dy) < 0.005 && !serverGroundTo && fluidUnder(level, tx, ty, tz) && !inFluid(level, to) && !inFluid(level, from)
                && (env & (BUBBLE | WEB)) == 0 && Flags.active(d, Check.JESUS)) {
            m.jesusTicks++;
            if (m.jesusTicks > Cfg.of(Check.JESUS).inum("ticks", 6) && vCheck == null && !lazyExempt(d, level, to)) {
                violation = "walked on top of a liquid for " + m.jesusTicks + " ticks";
                vCheck = Check.JESUS;
                vAmount = m.jesusTicks;
                m.jesusTicks = 0;
            }
        } else {
            m.jesusTicks = 0;
        }

        // ---------- omni-sprint ----------
        if (p.isSprinting() && claimGround && hd > 0.22 && velH == 0 && !fluid) {
            float yaw = pk.hasRotation() ? pk.getYRot(p.getYRot()) : p.getYRot();
            double moveYaw = Math.toDegrees(Math.atan2(-dx, dz));
            double diff = Math.abs(Mth.wrapDegrees(moveYaw - yaw));
            if (diff > 100) {
                m.sprintBuf += 1;
                if (m.sprintBuf > Cfg.of(Check.SPRINT).inum("ticks", 8) && vCheck == null) {
                    violation = "sprinting " + Math.round(diff) + " degrees away from where they face";
                    vCheck = Check.SPRINT;
                    vAmount = diff;
                    m.sprintBuf = 0;
                }
            } else {
                m.sprintBuf = Math.max(0, m.sprintBuf - 1);
            }
        }

        // ---------- result ----------
        if (vCheck != null) {
            boolean prevent = Flags.flag(d, vCheck, violation, vAmount);
            m.prevH = Math.min(hd, allowed);
            if (prevent && Cfg.of(vCheck).bool("setback", vCheck != Check.GROUND_SPOOF)) {
                setback(p, d);
                ci.cancel();
                return;
            }
        } else {
            m.prevH = hd;
            m.legalX = tx;
            m.legalY = ty;
            m.legalZ = tz;
        }
        if (kb != null) {
            velocityCheck(d, level, p, to, hd, dy, kb, fluid || stuck || climb);
            m.kbMoves++;
            if (m.kbMoves >= 3) m.kb = null;
        }
        if (claimGround) {
            m.groundY = ty;
            m.apexY = ty;
        } else {
            m.apexY = Math.max(m.apexY, ty);
        }
        m.carryFric = fricMax;
        m.prevSlipCarry = speedFactor;
        m.groundStart2 = m.lastClientGround;
        m.lastClientGround = claimGround;
        m.lastX = tx;
        m.lastY = ty;
        m.lastZ = tz;
    }

    private static void baseline(PData d, double x, double y, double z, double hd, double dy, boolean ground) {
        PData.Move m = d.move;
        m.prevH = hd;
        m.prevDy = dy;
        m.groundStart2 = ground;
        m.lastClientGround = ground;
        m.legalX = x;
        m.legalY = y;
        m.legalZ = z;
        m.lastX = x;
        m.lastY = y;
        m.lastZ = z;
        m.speedBuf = m.flyBuf = m.groundBuf = 0;
        m.fall = 0;
        m.spoofedThisFall = false;
        m.kb = null;
    }

    /** Exemptions that cost more, only looked at when a check is about to flag. */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean lazyExempt(PData d, ServerLevel level, AABB box) {
        if (d.ticks - d.move.pistonTick < 10) return true;
        if (movingTypes.isEmpty()) return false;
        double margin = Cfg.EXEMPT.dbl("platform_margin", 1.0);
        return !level.getEntities((Entity) null, box.inflate(margin + 2.0),
                e -> movingTypes.contains(BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString())
                        && e.getBoundingBox().inflate(margin).intersects(box)).isEmpty();
    }

    public static void setback(ServerPlayer p, PData d) {
        PData.Move m = d.move;
        m.ourSetback = true;
        m.setbacks++;
        m.lastSetback = System.currentTimeMillis();
        p.connection.teleport(m.legalX, m.legalY, m.legalZ, p.getYRot(), p.getXRot());
        m.prevH = 0;
        m.prevDy = 0;
        m.speedBuf = m.flyBuf = 0;
    }

    /** After vanilla handled the move: count vanilla's own rejections (phase / moved wrongly). */
    public static void afterMove(ServerGamePacketListenerImpl self, ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null) return;
        ServerGamePacketListenerAccessor acc = (ServerGamePacketListenerAccessor) self;
        // a teleport re-sent while one was already waiting (slow join) isn't a refusal
        if (acc.shieldwall$awaitingTeleport() != d.move.awaitingBefore && !d.move.ourSetback && !d.move.wasAwaiting) {
            Vec3 at = acc.shieldwall$awaitingPosition();
            if (at != null && at.distanceToSqr(p.position()) < 1e-6 && !p.isSleeping() && !p.isChangingDimension()) {
                d.move.ourSetback = false;
                d.move.legalX = at.x;
                d.move.legalY = at.y;
                d.move.legalZ = at.z;
                Flags.flag(d, Check.PHASE, "the server refused the move (moved wrongly or too quickly)");
            }
        }
    }

    public static void onTeleportAccept(ServerGamePacketListenerImpl self, ServerPlayer p) {
        PData d = PData.get(p);
        if (d == null) return;
        // the client answers every teleport with one extra move packet: it doesn't count against the timer
        d.move.timerBalance -= 50;
        if (((ServerGamePacketListenerAccessor) self).shieldwall$awaitingPosition() == null) {
            d.move.init = false;
            d.move.teleportTick = d.ticks;
            d.move.legalX = p.getX();
            d.move.legalY = p.getY();
            d.move.legalZ = p.getZ();
        }
    }

    // =====================================================================
    // sprint rules (vanilla client: no sprint at 6 food or less, while blind, using an item or gliding)
    // =====================================================================

    public static void onCommand(ServerPlayer p, ServerboundPlayerCommandPacket pk) {
        PData d = PData.get(p);
        if (d == null) return;
        if (pk.getAction() != ServerboundPlayerCommandPacket.Action.START_SPRINTING) return;
        d.move.sprintStartTick = d.ticks;
        if (!Flags.active(d, Check.SPRINT) || p.isPassenger() || p.mayFly() || d.ticks < d.graceUntil) return;
        String why = null;
        if (p.getFoodData().getFoodLevel() <= 5) why = "started sprinting with " + p.getFoodData().getFoodLevel() + " food";
        else if (p.hasEffect(MobEffects.BLINDNESS) && !Transactions.pending(d, Transactions.EFFECT)) why = "started sprinting while blind";
        else if (p.isUsingItem() && p.getTicksUsingItem() > 3) why = "started sprinting while using an item";
        else if (p.isFallFlying()) why = "started sprinting while gliding";
        if (why != null) Flags.flag(d, Check.SPRINT, why);
    }

    // =====================================================================
    // timer and blink
    // =====================================================================

    private static void timer(PData d) {
        PData.Move m = d.move;
        long now = System.nanoTime();
        if (m.timerLast == 0) {
            m.timerLast = now;
            return;
        }
        double elapsed = (now - m.timerLast) / 1_000_000.0;
        m.timerLast = now;
        // blink: a long silence, then a burst
        if (elapsed > Cfg.of(Check.BLINK).num("gap_ms", 1500)) {
            m.gapBefore = (long) elapsed;
            m.burst = 0;
            m.burstStart = now;
        }
        if (m.gapBefore > 0) {
            if ((now - m.burstStart) / 1_000_000.0 < 150) {
                m.burst++;
                if (m.burst >= Cfg.of(Check.BLINK).inum("burst_packets", 12) && Flags.active(d, Check.BLINK) && !Lag.paused()) {
                    Flags.flag(d, Check.BLINK, m.burst + " moves at once after " + m.gapBefore + " ms of silence");
                    m.gapBefore = 0;
                }
            } else {
                m.gapBefore = 0;
            }
        }
        if (!Flags.active(d, Check.TIMER) || Lag.spike() || d.ticks < d.graceUntil) return;
        m.timerBalance += 50.0 - elapsed;
        double floor = -Cfg.of(Check.TIMER).num("max_saved_ms", 1000);
        if (m.timerBalance < floor) m.timerBalance = floor;
        double limit = Cfg.of(Check.TIMER).num("limit_ms", 300);
        if (m.timerBalance > limit) {
            double over = m.timerBalance;
            m.timerBalance = 0;
            if (Flags.flag(d, Check.TIMER, "game running " + Math.round(over) + " ms ahead of real time", over / 50.0)
                    && d.player != null && Cfg.of(Check.TIMER).bool("setback", true)) {
                setback(d.player, d);
            }
        }
    }

    // =====================================================================
    // elytra
    // =====================================================================

    private static void elytra(PData d, double dx, double dy, double dz, double hd, CallbackInfo ci) {
        PData.Move m = d.move;
        if (!Flags.active(d, Check.ELYTRA)) return;
        boolean boost = d.ticks < m.fireworkUntil || Transactions.pendingVelocity(d) != null || m.kb != null;
        double speed = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double cap = Cfg.of(Check.ELYTRA).num("max_speed", 4.0);
        if (speed > cap && !boost) {
            if (Flags.flag(d, Check.ELYTRA, "gliding at " + Text.round(speed, 2) + " b/t (max " + cap + ")", speed - cap) && d.player != null) {
                setback(d.player, d);
                ci.cancel();
            }
            return;
        }
        // real elytra flight can't hover: with no boost it loses speed and drops
        if (!boost && hd < 0.15 && dy > -0.05) {
            m.elytraBuf += 1;
            if (m.elytraBuf > Cfg.of(Check.ELYTRA).inum("hover_ticks", 20)) {
                m.elytraBuf = 0;
                if (Flags.flag(d, Check.ELYTRA, "hovering on an elytra with no boost") && d.player != null) {
                    setback(d.player, d);
                    ci.cancel();
                }
            }
        } else {
            m.elytraBuf = Math.max(0, m.elytraBuf - 2);
        }
    }

    public static void onFirework(PData d) {
        d.move.fireworkUntil = d.ticks + 60;
    }

    // =====================================================================
    // velocity (anti-knockback)
    // =====================================================================

    private static void velocityCheck(PData d, ServerLevel level, ServerPlayer p, AABB to, double hd, double dy, Vec3 kb, boolean env) {
        PData.Move m = d.move;
        if (m.kbMoves != 0 || env || !Flags.active(d, Check.VELOCITY)) return;
        double kh = kb.horizontalDistance();
        double minPct = Cfg.of(Check.VELOCITY).num("min_kb_percent", 0.5);
        double resist = p.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE);
        if (kh < 0.25 || resist > 0.01) return;
        // something in the way (wall, ceiling) can stop knockback for real
        AABB pushed = to.move(kb.x, 0, kb.z);
        if (!level.noCollision(p, pushed)) return;
        double need = kh * minPct - 0.13;
        if (hd < need) {
            m.kbBuf += 1;
            if (m.kbBuf >= Cfg.of(Check.VELOCITY).num("times", 2)) {
                m.kbBuf = 0;
                Flags.flag(d, Check.VELOCITY, "took " + Math.round(hd / kh * 100) + "% of the knockback (" + Text.round(kh, 2) + " sent)", need - hd);
            }
        } else {
            m.kbBuf = Math.max(0, m.kbBuf - 0.5);
        }
    }

    // =====================================================================
    // vehicles
    // =====================================================================

    public static void onVehicle(ServerPlayer p, ServerboundMoveVehiclePacket pk, CallbackInfo ci) {
        PData d = PData.get(p);
        if (d == null) return;
        Entity v = p.getRootVehicle();
        if (v == p || v.getControllingPassenger() != p) return;
        if (d.frozen || d.guardLocked) {
            p.connection.send(new ClientboundMoveVehiclePacket(v));
            ci.cancel();
            return;
        }
        if (!Flags.active(d, Check.VEHICLE) || d.ticks < d.graceUntil || p.isCreative()) return;
        PData.Move m = d.move;
        double dx = pk.getX() - v.getX(), dy = pk.getY() - v.getY(), dz = pk.getZ() - v.getZ();
        double hd = Math.sqrt(dx * dx + dz * dz);
        String type = BuiltInRegistries.ENTITY_TYPE.getKey(v.getType()).toString();
        double cap;
        double listed = Cfg.EXEMPT.dbl("checked_vehicles.\"" + type + "\"", -1);
        if (listed > 0) cap = listed;
        else if (v instanceof Boat) cap = Cfg.of(Check.VEHICLE).num("boat_max_speed", 4.0);
        else if (v instanceof LivingEntity le && le.getAttributes().hasAttribute(Attributes.MOVEMENT_SPEED)) {
            cap = le.getAttributeValue(Attributes.MOVEMENT_SPEED) / 0.454 * 1.3 + 0.35;
        } else {
            return; // unknown modded vehicle with no speed of its own: learn mode records it
        }
        boolean vel = Transactions.pendingVelocity(d) != null || d.ticks - m.lastVelTick < 5;
        if (hd > cap && !vel) {
            m.vehicleBuf += hd - cap;
            if (m.vehicleBuf > 0.5) {
                m.vehicleBuf = 0;
                if (Flags.flag(d, Check.VEHICLE, type + " moved " + Text.round(hd, 2) + " b/t (max " + Text.round(cap, 2) + ")", hd - cap)) {
                    p.connection.send(new ClientboundMoveVehiclePacket(v));
                    ci.cancel();
                    return;
                }
            }
        } else {
            m.vehicleBuf = Math.max(0, m.vehicleBuf - 0.05);
        }
        boolean canFly = v.isNoGravity() || v instanceof LivingEntity le2 && le2.getAttributes().hasAttribute(Attributes.FLYING_SPEED)
                && le2.getAttributeValue(Attributes.FLYING_SPEED) > 0;
        AABB box = v.getBoundingBox().move(dx, dy, dz);
        ServerLevel level = p.serverLevel();
        boolean ground = solidBelow(level, v, box) || (env(level, box.inflate(0.2)) & (FLUID | BUBBLE)) != 0;
        if (canFly || ground || dy < -0.04) {
            m.vehicleAirTicks = 0;
        } else {
            m.vehicleAirTicks++;
            if (m.vehicleAirTicks > Cfg.of(Check.VEHICLE).inum("air_ticks", 60)) {
                m.vehicleAirTicks = 0;
                if (Flags.flag(d, Check.VEHICLE, type + " stayed in the air without falling")) {
                    p.connection.send(new ClientboundMoveVehiclePacket(v));
                    ci.cancel();
                }
            }
        }
    }

    // =====================================================================
    // fall damage the cheat dodged
    // =====================================================================

    private static void fallTracking(PData d, ServerPlayer p, double dy, boolean serverGround, boolean soft) {
        PData.Move m = d.move;
        if (soft || dy > 0) {
            m.fall = 0;
            m.spoofedThisFall = false;
            return;
        }
        if (!serverGround) {
            m.fall -= dy;
            return;
        }
        if (m.spoofedThisFall && m.fall > p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) && Cfg.of(Check.GROUND_SPOOF).bool("fix_fall_damage", true)
                && Cfg.of(Check.GROUND_SPOOF).prevent) {
            float dist = (float) m.fall;
            p.causeFallDamage(dist, 1.0f, p.damageSources().fall());
        }
        m.fall = 0;
        m.spoofedThisFall = false;
    }

    // =====================================================================
    // world queries
    // =====================================================================

    static boolean solidBelow(ServerLevel level, Entity e, AABB box) {
        return !level.noCollision(e, box.move(0, -0.06, 0).deflate(1e-4, 0, 1e-4));
    }

    private static double heightAbove(ServerLevel level, ServerPlayer p, AABB box) {
        for (double h = 0.1; h < 10; h += 0.5) if (!level.noCollision(p, box.move(0, -h, 0))) return h;
        return 10;
    }

    private static boolean wallContact(ServerLevel level, ServerPlayer p, AABB box) {
        return !level.noCollision(p, box.inflate(0.06, -0.01, 0.06));
    }

    /** Min and max friction of the blocks under the box (centre and corners). */
    private static double[] friction(ServerLevel level, ServerPlayer p, double x, double y, double z) {
        double half = p.getBbWidth() / 2 - 0.01;
        double min = 10, max = 0;
        int by = Mth.floor(y - 0.5000001);
        double[][] pts = {{x, z}, {x - half, z - half}, {x + half, z - half}, {x - half, z + half}, {x + half, z + half}};
        for (double[] pt : pts) {
            BlockPos pos = BlockPos.containing(pt[0], by, pt[1]);
            BlockState st = level.getBlockState(pos);
            double f = st.isAir() ? 0.6 : st.getFriction(level, pos, p);
            min = Math.min(min, f);
            max = Math.max(max, f);
        }
        return new double[]{Math.max(0.1, min), Math.max(0.1, max)};
    }

    private static boolean climbable(ServerLevel level, ServerPlayer p, double x, double y, double z) {
        BlockPos pos = BlockPos.containing(x, y, z);
        BlockState st = level.getBlockState(pos);
        return st.is(BlockTags.CLIMBABLE) || st.isLadder(level, pos, p) || st.getBlock() instanceof PowderSnowBlock;
    }

    private static boolean bouncy(ServerLevel level, double x, double y, double z) {
        BlockState st = level.getBlockState(BlockPos.containing(x, y - 0.2, z));
        return st.getBlock() instanceof SlimeBlock || st.getBlock() instanceof BedBlock || st.is(BlockTags.BEDS);
    }

    /** Is the box really in a liquid (below its surface), not just next to one? */
    private static boolean inFluid(ServerLevel level, AABB box) {
        AABB b = box.deflate(0.001);
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int x = Mth.floor(b.minX); x <= Mth.floor(b.maxX); x++) for (int y = Mth.floor(b.minY); y <= Mth.floor(b.maxY); y++)
            for (int z = Mth.floor(b.minZ); z <= Mth.floor(b.maxZ); z++) {
                var fs = level.getFluidState(mp.set(x, y, z));
                if (!fs.isEmpty() && b.minY < y + fs.getHeight(level, mp)) return true;
            }
        return false;
    }

    private static boolean fluidUnder(ServerLevel level, double x, double y, double z) {
        return !level.getFluidState(BlockPos.containing(x, y - 0.05, z)).isEmpty();
    }

    /** One pass over the blocks around the player. */
    static int env(ServerLevel level, AABB box) {
        int out = 0;
        int x0 = Mth.floor(box.minX), y0 = Mth.floor(box.minY), z0 = Mth.floor(box.minZ);
        int x1 = Mth.floor(box.maxX), y1 = Mth.floor(box.maxY), z1 = Mth.floor(box.maxZ);
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
            BlockState st = level.getBlockState(mp.set(x, y, z));
            if (st.isAir()) continue;
            if (!st.getFluidState().isEmpty()) out |= FLUID;
            var b = st.getBlock();
            if (b instanceof WebBlock || b instanceof SweetBerryBushBlock) out |= WEB;
            else if (b instanceof BubbleColumnBlock) out |= BUBBLE;
            else if (b instanceof HoneyBlock) out |= HONEY;
            else if (b instanceof PowderSnowBlock) out |= POWDER;
            else if (st.is(Blocks.MOVING_PISTON)) out |= PISTON;
        }
        return out;
    }
}
