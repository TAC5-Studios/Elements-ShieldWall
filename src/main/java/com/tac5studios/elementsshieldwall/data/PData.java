package com.tac5studios.elementsshieldwall.data;

import com.tac5studios.elementsshieldwall.check.Check;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Everything ShieldWall tracks for one online player. Fixed size; dropped when they leave (levels kept a while). */
public final class PData {

    private static final Map<UUID, PData> ONLINE = new ConcurrentHashMap<>();
    /** Levels kept after leaving, for vl_keep_minutes. */
    private static final Map<UUID, Kept> KEPT = new ConcurrentHashMap<>();

    public record Kept(double[] vl, Map<Check, ArrayDeque<Long>> flags, long leftAt, long lastFlag) {}

    public final UUID id;
    public final String name;
    public ServerPlayer player;
    public int ticks;
    public int graceUntil = 40;
    public int rideGraceUntil;

    // ---------- violations ----------
    public final double[] vl = new double[Check.values().length];
    public final Map<Check, ArrayDeque<Long>> flags = new EnumMap<>(Check.class);
    public final long[] lastAlert = new long[Check.values().length];
    public final int[] suppressed = new int[Check.values().length];
    public long lastFlag;

    // ---------- exemptions ----------
    public final long[] exemptUntil = new long[Check.values().length];
    public long exemptAllUntil;
    public String exemptBy = "";
    public long bypassAt;
    public boolean bypassAll;
    public final boolean[] bypass = new boolean[Check.values().length];

    // ---------- position history (for reach and evidence) ----------
    public final Hist hist = new Hist(40);

    // ---------- movement ----------
    public final Move move = new Move();
    // ---------- transactions ----------
    public final Trans trans = new Trans();
    // ---------- combat ----------
    public final Combat combat = new Combat();
    // ---------- world ----------
    public final WorldState world = new WorldState();
    // ---------- packets ----------
    public final Packets packets = new Packets();

    // ---------- staff / punish ----------
    public boolean frozen;
    public boolean guardLocked;
    public int pinTries;
    public boolean jailed;
    public boolean alertsOn = true;
    public Vec3 spectateBack;
    public net.minecraft.world.level.GameType spectateMode;
    public net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> spectateDim;
    public UUID spectating;

    // ---------- misc ----------
    public long combatTagUntil;
    public String brand = "";
    public Set<String> channels = new HashSet<>();
    public final Map<String, Object> extra = new HashMap<>();

    private PData(UUID id, String name) {
        this.id = id;
        this.name = name;
    }

    public static PData join(ServerPlayer p) {
        PData d = new PData(p.getUUID(), p.getGameProfile().getName());
        d.player = p;
        Kept k = KEPT.remove(p.getUUID());
        if (k != null) {
            System.arraycopy(k.vl, 0, d.vl, 0, d.vl.length);
            d.flags.putAll(k.flags);
            d.lastFlag = k.lastFlag;
        }
        ONLINE.put(p.getUUID(), d);
        return d;
    }

    public static PData leave(UUID id) {
        PData d = ONLINE.remove(id);
        if (d != null) KEPT.put(id, new Kept(d.vl.clone(), new EnumMap<>(d.flags), System.currentTimeMillis(), d.lastFlag));
        return d;
    }

    public static PData get(ServerPlayer p) {
        return p == null ? null : ONLINE.get(p.getUUID());
    }

    public static PData get(UUID id) {
        return ONLINE.get(id);
    }

    public static java.util.Collection<PData> online() {
        return ONLINE.values();
    }

    public static void pruneKept(long keepMs) {
        long cut = System.currentTimeMillis() - keepMs;
        KEPT.values().removeIf(k -> k.leftAt < cut);
    }

    public static void clearAll() {
        ONLINE.clear();
        KEPT.clear();
    }

    public double totalVl() {
        double t = 0;
        for (double v : vl) t += v;
        return t;
    }

    // =====================================================================

    /** Ring buffer of per-tick snapshots. */
    public static final class Hist {
        public final double[] x, y, z, w, h;
        public final float[] yaw, pitch;
        public final boolean[] ground;
        public final int[] tick;
        private int head = -1, size;

        Hist(int n) {
            x = new double[n];
            y = new double[n];
            z = new double[n];
            w = new double[n];
            h = new double[n];
            yaw = new float[n];
            pitch = new float[n];
            ground = new boolean[n];
            tick = new int[n];
        }

        public void push(ServerPlayer p, int t) {
            head = (head + 1) % x.length;
            x[head] = p.getX();
            y[head] = p.getY();
            z[head] = p.getZ();
            w[head] = p.getBbWidth();
            h[head] = p.getBbHeight();
            yaw[head] = p.getYRot();
            pitch[head] = p.getXRot();
            ground[head] = p.onGround();
            tick[head] = t;
            if (size < x.length) size++;
        }

        public int size() {
            return size;
        }

        /** Index of the snapshot "back" ticks ago (0 = newest), or -1. */
        public int at(int back) {
            if (back < 0 || back >= size) return -1;
            return Math.floorMod(head - back, x.length);
        }
    }

    public static final class Move {
        public boolean init;
        public double lastX, lastY, lastZ;
        public double legalX, legalY, legalZ;
        public double prevH, prevDy;
        public boolean groundStart, groundStart2;
        public double carryFric = 0.91, prevSlipCarry = 0.91;
        public double speedBuf, flyBuf, groundBuf, jesusBuf, slowBuf, climbBuf, sprintBuf;
        public int airTicks;
        public double fall;
        public boolean spoofedThisFall;
        public double lastFallSpeed;
        public int bounceTicks;
        public int skip;
        public int setbacks;
        public long lastSetback;
        public int jesusTicks;
        public int usingTicks, sneakTicks;
        public double apexY, groundY;
        public boolean lastClientGround;
        public int sprintStartTick = -100;
        // elytra
        public double elytraEnergy = Double.NaN;
        public double elytraBuf;
        public int fireworkUntil;
        // timer / blink
        public long timerLast;
        public double timerBalance;
        public long lastMovePacket;
        public int burst;
        public long burstStart;
        public long gapBefore;
        // vehicle
        public int vehicleAirTicks;
        public double vehicleBuf;
        // velocity check
        public Vec3 kb;
        public int kbMoves;
        public double kbBuf;
        public int lastVelTick = -100;
        public double velH, velUp;
        public int teleportTick = -100;
        public int pistonTick = -100;
        // vanilla rejections
        public int awaitingBefore;
        public boolean ourSetback;
        public boolean wasAwaiting;
        // macros
        public final long[] macroSamples = new long[1200];
        public int macroHead, macroSize;
        public int macroSince;
        // pathing
        public int roundRot;
    }

    public static final class Trans {
        public final ArrayDeque<long[]> pending = new ArrayDeque<>(); // {id, sentNanos, type, flagged}
        public final Map<Integer, Vec3> vectors = new HashMap<>();
        public int nextId = -1;
        public double rtt = -1;
        public long lastPong;
        public int blockTick = -1;
        public int lastAppliedTick = -100;
        public int blockPongTick = -100;
        public double spoofBuf;
    }

    public static final class Combat {
        public final ArrayDeque<Long> clicks = new ArrayDeque<>();
        /** Holding left click on a block: the client swings every tick, which isn't clicking. */
        public boolean digging;
        public long digEnd;
        public boolean attackNoSwing;
        public int attacksSinceMove;
        public int lastTarget = Integer.MIN_VALUE;
        public int pendingTarget = Integer.MIN_VALUE;
        public int pendingTick;
        public float pendYaw, pendPitch;
        public long lastCombat;
        public double reachBuf, hitboxBuf, critBuf, auraBuf, wallsBuf;
        // aim
        public final float[] pitchDeltas = new float[60];
        public int pdHead, pdSize;
        public int noStepCombat, noStepIdle;
        public float lastYaw, lastPitch;
        // totems
        public long totemUsedAt;
        public int fastSwaps;
        public long firstFastSwap;
    }

    public static final class WorldState {
        public net.minecraft.core.BlockPos breaking;
        public int breakStartTick;
        public float breakPerTick;
        public double breakBuf;
        public final ArrayDeque<Long> breaks = new ArrayDeque<>();
        public int placesTick = -1, placesThisTick;
        public double placeBuf, scaffoldBuf, towerBuf;
        public final ArrayDeque<double[]> towerPlaces = new ArrayDeque<>();
        public int clicksTick = -1, clicksThisTick;
        public long lastStart;
        public int startsTick = -1, startsThisTick;
        // mining
        public final ArrayDeque<double[]> mined = new ArrayDeque<>(); // {weight, isOre}
        public double oreScore, stoneCount;
        public final ArrayDeque<long[]> path = new ArrayDeque<>(); // mined positions
        public final ArrayDeque<Long> decoyHits = new ArrayDeque<>();
        // seen positions for unseen containers: one per second
        public final ArrayDeque<Vec3> seenFrom = new ArrayDeque<>();
    }

    public static final class Packets {
        public int lastSlot = -1;
        public long floodWindow;
        public int floodCount;
        public final Map<String, int[]> perType = new HashMap<>();
        public final Map<String, long[]> channelRate = new HashMap<>();
        public int pathRound;
        public double pingSpoofBuf;
    }
}
