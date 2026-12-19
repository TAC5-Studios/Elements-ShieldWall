package com.tac5studios.elementsshieldwall.checks;

import com.tac5studios.elementsshieldwall.ElementsShieldWall;
import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Budget;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.mixin.ChunkMapAccessor;
import com.tac5studios.elementsshieldwall.perm.Perm;
import com.tac5studios.elementsshieldwall.util.ShieldTracked;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Anti-ESP (off by default): other players further than hide_distance with no line of sight aren't sent.
 * Aim tracking (alert only): following hidden players far more closely than chance.
 */
@SuppressWarnings("resource") // Level is only read, never owned
public final class AntiEsp {

    /** viewer -> target entity id -> {tick checked, visible}. */
    private static final Map<UUID, Map<Integer, int[]>> SIGHT = new ConcurrentHashMap<>();
    private static int tick;

    private AntiEsp() {}

    public static boolean hidden(ServerPlayer viewer, ServerPlayer target) {
        if (!Features.on("anti_esp") || Budget.shed("anti_esp")) return false;
        if (viewer.isSpectator() || target.isSpectator() || target.isAlliedTo(viewer) && Cfg.ESP.bool("show_teammates", true)) return false;
        PData d = PData.get(viewer);
        if (d == null || bypass(d)) return false;
        double hide = Cfg.ESP.dbl("hide_distance", 24);
        if (viewer.distanceToSqr(target) <= hide * hide) return false;
        return !sees(viewer, target, Cfg.ESP.num("recheck_ticks", 5));
    }

    private static boolean bypass(PData d) {
        Object at = d.extra.get("espBypassAt");
        if (at instanceof Integer t && d.ticks - t < 100) return Boolean.TRUE.equals(d.extra.get("espBypass"));
        boolean b = Perm.has(d.player, ElementsShieldWall.PERM_NS + ".bypass.esp");
        d.extra.put("espBypass", b);
        d.extra.put("espBypassAt", d.ticks);
        return b;
    }

    /** Line of sight from the viewer's eyes to any corner of the target's hitbox, cached for "every" ticks. */
    static boolean sees(ServerPlayer viewer, ServerPlayer target, int every) {
        Map<Integer, int[]> m = SIGHT.computeIfAbsent(viewer.getUUID(), k -> new ConcurrentHashMap<>());
        int[] c = m.get(target.getId());
        if (c != null && tick - c[0] < every) return c[1] == 1;
        long t0 = Budget.start();
        Boolean v = los(viewer, target);
        Budget.part("anti_esp_rays", t0);
        if (v == null) return c == null || c[1] == 1; // out of ray budget: keep the last answer
        m.put(target.getId(), new int[]{tick, v ? 1 : 0});
        return v;
    }

    private static Boolean los(ServerPlayer viewer, ServerPlayer target) {
        ServerLevel level = viewer.serverLevel();
        Vec3 eye = viewer.getEyePosition();
        AABB b = target.getBoundingBox();
        Vec3[] pts = {b.getCenter(), new Vec3(b.getCenter().x, b.maxY - 0.1, b.getCenter().z), new Vec3(b.minX, b.minY, b.minZ), new Vec3(b.maxX, b.maxY, b.maxZ), new Vec3(b.minX, b.maxY, b.maxZ),
                new Vec3(b.maxX, b.minY, b.minZ), new Vec3(b.minX, b.maxY, b.minZ), new Vec3(b.maxX, b.minY, b.maxZ),
                new Vec3(b.minX, b.minY, b.maxZ), new Vec3(b.maxX, b.maxY, b.minZ)};
        for (Vec3 pt : pts) {
            if (!Budget.rayLow()) return null;
            if (level.clip(new ClipContext(eye, pt, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, viewer)).getType() == HitResult.Type.MISS) return true;
        }
        return false;
    }

    /** Every tick: re-run the tracker for pairs that are due, so players show again as soon as there is a clear line. */
    public static void tick(MinecraftServer server) {
        tick++;
        boolean esp = Features.on("anti_esp") && !Budget.shed("anti_esp");
        int every = Math.max(1, Cfg.ESP.num("recheck_ticks", 5));
        if (esp) {
            for (ServerLevel level : server.getAllLevels()) {
                var map = ((ChunkMapAccessor) level.getChunkSource().chunkMap).shieldwall$entityMap();
                for (ServerPlayer target : level.players()) {
                    if (Math.floorMod(target.getId(), every) != tick % every) continue; // spread the work over the recheck ticks
                    Object te = map.get(target.getId());
                    if (!(te instanceof ShieldTracked st)) continue;
                    for (ServerPlayer viewer : level.players()) {
                        if (viewer == target || viewer.distanceToSqr(target) > 160 * 160) continue;
                        boolean shown = st.shieldwall$sees(viewer);
                        boolean hide = hidden(viewer, target);
                        if (shown == hide) {
                            long t0 = Budget.start();
                            st.shieldwall$update(viewer);
                            Budget.part("anti_esp_resend", t0);
                        }
                    }
                }
            }
        }
        if (tick % 20 == 0 && Features.on("esp_aim") && !Budget.shed("esp_aim")) aim(server);
    }

    // =====================================================================
    // aim tracking
    // =====================================================================

    /**
     * Once a second per player: a ray test is only spent when the player looks straight at another player
     * (within aim_angle). Looking at hidden players again and again, far more than chance, alerts staff.
     */
    private static void aim(MinecraftServer server) {
        double range = Cfg.ESP.dbl("aim_range", 48);
        double maxAngle = Cfg.ESP.dbl("aim_angle", 5);
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            PData d = PData.get(viewer);
            if (!Flags.active(d, Check.ESP_AIM) || viewer.isSpectator()) continue;
            Vec3 look = viewer.getLookAngle();
            Vec3 eye = viewer.getEyePosition();
            boolean anyNear = false, following = false;
            for (ServerPlayer t : viewer.serverLevel().players()) {
                if (t == viewer || t.isSpectator()) continue;
                double dist = viewer.distanceToSqr(t);
                if (dist > range * range || dist < 64) continue;
                anyNear = true;
                Vec3 to = t.getBoundingBox().getCenter().subtract(eye).normalize();
                double angle = Math.toDegrees(Math.acos(Mth.clamp(look.dot(to), -1, 1)));
                if (angle > maxAngle) continue;
                if (!sees(viewer, t, 20)) following = true;
            }
            if (!anyNear) continue;
            Map<String, Object> e = d.extra;
            int samples = e.get("aimSamples") instanceof Integer i ? i : 0;
            int hits = e.get("aimHits") instanceof Integer i ? i : 0;
            samples++;
            if (following) hits++;
            int window = Cfg.ESP.num("aim_window_minutes", 5) * 60;
            if (samples >= window) {
                if (hits >= Cfg.ESP.num("aim_min_seconds", 30) && hits > samples * Cfg.ESP.dbl("aim_ratio", 0.2)) {
                    Flags.flag(d, Check.ESP_AIM, "looked straight at hidden players " + hits + " of " + samples + " seconds");
                }
                samples = 0;
                hits = 0;
            }
            e.put("aimSamples", samples);
            e.put("aimHits", hits);
        }
    }

    public static void forget(UUID id) {
        SIGHT.remove(id);
    }
}
