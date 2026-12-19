package com.tac5studios.elementsshieldwall.checks;

import com.tac5studios.elementsshieldwall.check.Check;
import com.tac5studios.elementsshieldwall.config.Cfg;
import com.tac5studios.elementsshieldwall.config.Features;
import com.tac5studios.elementsshieldwall.core.Alerts;
import com.tac5studios.elementsshieldwall.core.Budget;
import com.tac5studios.elementsshieldwall.core.Flags;
import com.tac5studios.elementsshieldwall.data.PData;
import com.tac5studios.elementsshieldwall.util.Text;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** X-ray backup: hidden-ore ratio per player and decoy ores only the player's own client sees. */
@SuppressWarnings("resource") // Level is only read, never owned
public final class Mining {

    private static final TagKey<Block> ORES = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("c", "ores"));
    /** player -> chunk -> decoy block positions. */
    private static final Map<UUID, Map<Long, List<Long>>> DECOYS = new ConcurrentHashMap<>();

    private Mining() {}

    // =====================================================================
    // hidden-ore ratio
    // =====================================================================

    /** A block broken by the player's own packet (vein mining by other mods doesn't count). */
    public static void onBreak(ServerPlayer p, ServerLevel level, BlockPos pos, BlockState st) {
        PData d = PData.get(p);
        revealAround(level, pos);
        if (d == null || !(d.extra.get("packetBreak") instanceof BlockPos pb) || !pb.equals(pos)) return;
        if (!Flags.active(d, Check.XRAY_PATTERN) || p.isCreative() || Budget.shed("weak")) return;
        PData.WorldState w = d.world;
        if (stone(st)) {
            double found = 0;
            for (Direction dir : Direction.values()) {
                BlockPos n = pos.relative(dir);
                BlockState ns = level.getBlockState(n);
                if (!ns.is(ORES)) continue;
                if (hiddenExcept(level, n, pos)) found += weight(ns);
            }
            w.mined.addLast(new double[]{found, 1});
        }
        int window = Cfg.MINING.num("window_blocks", 500);
        while (w.mined.size() > window) w.mined.pollFirst();
        double ores = 0, stones = 0;
        for (double[] m : w.mined) {
            ores += m[0];
            stones += m[1];
        }
        if (stones < Cfg.MINING.num("min_blocks", 100)) return;
        double ratio = ores / stones;
        String dim = level.dimension().location().toString();
        double limit = Cfg.MINING.dbl("ore_ratio_limit.\"" + dim + "\"", Cfg.MINING.dbl("ore_ratio_limit.default", 0.03));
        if (ratio > limit) {
            w.mined.clear();
            Flags.flag(d, Check.XRAY_PATTERN, "found hidden ores at " + Text.round(ratio * 100, 1) + "% of stone mined (limit " + Text.round(limit * 100, 1) + "%)");
        }
    }

    private static boolean stone(BlockState st) {
        return st.is(BlockTags.BASE_STONE_OVERWORLD) || st.is(BlockTags.BASE_STONE_NETHER) || st.is(Blocks.DEEPSLATE) || st.is(Blocks.TUFF);
    }

    /** True if the ore touched no air or liquid except through "except". */
    private static boolean hiddenExcept(ServerLevel level, BlockPos ore, BlockPos except) {
        for (Direction dir : Direction.values()) {
            BlockPos n = ore.relative(dir);
            if (n.equals(except)) continue;
            BlockState s = level.getBlockState(n);
            if (s.isAir() || !s.getFluidState().isEmpty()) return false;
        }
        return true;
    }

    private static double weight(BlockState st) {
        String id = BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
        return Cfg.MINING.dbl("ore_weights.\"" + id + "\"", Cfg.MINING.dbl("ore_weights.default", 0.1));
    }

    // =====================================================================
    // decoy ores
    // =====================================================================

    public static void onChunkSent(ServerPlayer p, ServerLevel level, ChunkPos cp) {
        if (!Features.on("decoys") || Budget.shed("decoys") || p.isCreative() || p.isSpectator()) return;
        PData d = PData.get(p);
        if (d == null || Flags.exempt(d, Check.DECOY_ORE)) return;
        boolean nether = level.dimension() == Level.NETHER;
        if (level.dimension() != Level.OVERWORLD && !nether) return;
        int n = Cfg.MINING.num("decoys_per_chunk", 2);
        int maxY = Cfg.MINING.num(nether ? "decoy_max_y_nether" : "decoy_max_y", nether ? 40 : 16);
        int minY = level.getMinBuildHeight() + 5;
        if (maxY <= minY || n <= 0) return;
        RandomSource r = RandomSource.create(p.getUUID().getLeastSignificantBits() ^ cp.toLong() * 31 ^ level.getSeed());
        List<Long> placed = new ArrayList<>();
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int tries = 0; tries < 30 && placed.size() < n; tries++) {
            int x = cp.getMinBlockX() + 1 + r.nextInt(14), z = cp.getMinBlockZ() + 1 + r.nextInt(14);
            int y = minY + r.nextInt(maxY - minY);
            mp.set(x, y, z);
            BlockState host = level.getBlockState(mp);
            if (!stone(host) || host.is(ORES)) continue;
            boolean buried = true;
            for (Direction dir : Direction.values()) {
                BlockState ns = level.getBlockState(mp.relative(dir));
                if (!stone(ns) || ns.is(ORES)) {
                    buried = false;
                    break;
                }
            }
            if (!buried) continue;
            BlockState fake = nether ? Blocks.ANCIENT_DEBRIS.defaultBlockState()
                    : host.is(Blocks.DEEPSLATE) || host.is(Blocks.TUFF) ? Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState() : Blocks.DIAMOND_ORE.defaultBlockState();
            p.connection.send(new ClientboundBlockUpdatePacket(mp.immutable(), fake));
            placed.add(mp.asLong());
        }
        if (!placed.isEmpty()) DECOYS.computeIfAbsent(p.getUUID(), k -> new ConcurrentHashMap<>()).put(cp.toLong(), placed);
    }

    public static void onChunkUnwatch(ServerPlayer p, ChunkPos cp) {
        Map<Long, List<Long>> m = DECOYS.get(p.getUUID());
        if (m != null) m.remove(cp.toLong());
    }

    public static void forget(UUID id) {
        DECOYS.remove(id);
    }

    /** The player started breaking a block: any decoy next to it gets the real block first. */
    public static void onStartBreak(PData d, BlockPos pos) {
        ServerPlayer p = d.player;
        if (p == null) return;
        d.world.path.addLast(new long[]{pos.asLong(), System.currentTimeMillis()});
        while (d.world.path.size() > 30) d.world.path.pollFirst();
        Map<Long, List<Long>> m = DECOYS.get(p.getUUID());
        if (m == null) return;
        ServerLevel level = p.serverLevel();
        for (BlockPos c : around(pos)) {
            List<Long> list = m.get(ChunkPos.asLong(c.getX() >> 4, c.getZ() >> 4));
            if (list == null || !list.remove(c.asLong())) continue;
            p.connection.send(new ClientboundBlockUpdatePacket(level, c));
            if (c.equals(pos)) {
                Flags.flag(d, Check.DECOY_ORE, "started mining a buried decoy ore directly");
                continue;
            }
            approach(d, c);
        }
    }

    /** Did the tunnel turn towards this decoy from far away? */
    private static void approach(PData d, BlockPos decoy) {
        List<long[]> path = new ArrayList<>(d.world.path);
        long now = System.currentTimeMillis();
        path.removeIf(e -> now - e[1] > 180_000);
        if (path.size() < 4) return;
        List<BlockPos> pts = new ArrayList<>();
        for (int i = Math.max(0, path.size() - 14); i < path.size(); i++) pts.add(BlockPos.of(path.get(i)[0]));
        double start = Math.sqrt(pts.getFirst().distSqr(decoy));
        if (start < Cfg.MINING.num("decoy_min_distance", 6)) return;
        int closer = 0, turns = 0;
        int lastDx = 0, lastDz = 0;
        for (int i = 1; i < pts.size(); i++) {
            if (pts.get(i).distSqr(decoy) < pts.get(i - 1).distSqr(decoy)) closer++;
            int dx = Integer.signum(pts.get(i).getX() - pts.get(i - 1).getX()), dz = Integer.signum(pts.get(i).getZ() - pts.get(i - 1).getZ());
            if ((dx != 0 || dz != 0) && (lastDx != 0 || lastDz != 0) && (dx != lastDx || dz != lastDz)) turns++;
            if (dx != 0 || dz != 0) {
                lastDx = dx;
                lastDz = dz;
            }
        }
        if (turns == 0 || closer < (pts.size() - 1) * 0.75) return;
        var hits = d.world.decoyHits;
        hits.addLast(now);
        while (!hits.isEmpty() && now - hits.peekFirst() > 3_600_000) hits.pollFirst();
        Flags.flag(d, Check.DECOY_ORE, "tunnelled " + Math.round(start) + " blocks straight to a decoy ore (" + hits.size() + " this hour)");
        if (hits.size() >= Cfg.MINING.num("decoy_alert_at", 3)) {
            Alerts.staff("&c" + d.name + " &7reached &f" + hits.size() + " &7decoy ores this hour", d.name);
            hits.clear();
        }
    }

    private static List<BlockPos> around(BlockPos p) {
        List<BlockPos> out = new ArrayList<>(7);
        out.add(p);
        for (Direction dir : Direction.values()) out.add(p.relative(dir));
        return out;
    }

    /** A block changed for real (any player, explosion): decoys next to it show the real block to everyone. */
    public static void revealAround(ServerLevel level, BlockPos pos) {
        if (DECOYS.isEmpty()) return;
        for (Map.Entry<UUID, Map<Long, List<Long>>> e : DECOYS.entrySet()) {
            ServerPlayer p = level.getServer().getPlayerList().getPlayer(e.getKey());
            if (p == null || p.level() != level) continue;
            for (BlockPos c : around(pos)) {
                List<Long> list = e.getValue().get(ChunkPos.asLong(c.getX() >> 4, c.getZ() >> 4));
                if (list != null && list.remove(c.asLong())) p.connection.send(new ClientboundBlockUpdatePacket(level, c));
            }
        }
    }

    /** A block change was sent to the player: a decoy next to it shows the real block (it may now be in view). */
    public static void onBlockPacket(ServerPlayer p, BlockPos pos) {
        Map<Long, List<Long>> m = DECOYS.get(p.getUUID());
        if (m == null || m.isEmpty()) return;
        for (BlockPos c : around(pos)) {
            if (c.equals(pos)) continue;
            List<Long> list = m.get(ChunkPos.asLong(c.getX() >> 4, c.getZ() >> 4));
            if (list != null && list.remove(c.asLong())) p.connection.send(new ClientboundBlockUpdatePacket(p.level(), c));
        }
    }

    public static void onExplosion(ServerLevel level, List<BlockPos> blocks) {
        for (BlockPos b : blocks) revealAround(level, b);
    }

    public static int decoyCount(UUID id) {
        Map<Long, List<Long>> m = DECOYS.get(id);
        int n = 0;
        if (m != null) for (List<Long> l : m.values()) n += l.size();
        return n;
    }
}
