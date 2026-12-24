package io.github.profetgit.countryroads.plan;

import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.world.TerrainSampler;
import io.github.profetgit.countryroads.world.VillageOracle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/**
 * The road network of one level. Edges are a relative-neighbourhood graph of villages (contains the minimum spanning
 * tree plus a few natural loops), decided from villages near each 512-block region only, so every chunk sees the
 * same answer no matter which order chunks generate in. Plans are computed on a planner pool and memoised.
 *
 * <p>Fallback edges: when an RNG edge cannot be routed and its villages are left in different local road groups, the
 * shortest other pair that keeps one of its villages and takes any village of the other group within MAX_EDGE, and that
 * does route, is built instead. Candidates are listed per region from geometry alone; whether one is built is a future
 * composed from the RNG plans, so chunks still agree. Fallbacks are never trunks of anything.
 */
public final class RoadNetwork {
    /** Longest link between two village clusters (see isLink). */
    public static final int MAX_EDGE = Integer.getInteger("countryroads.maxEdge", 2000);
    /** Longest RNG edge and longest fallback: the network inside a cluster of villages that are this close, as before the links. */
    public static final int RNG_MAX = Integer.getInteger("countryroads.rngMax", 1200);
    private static final int FALLBACK_TRIES = Integer.getInteger("countryroads.fallbackTries", 4);
    private static final boolean FALLBACKS = !Boolean.getBoolean("countryroads.noFallback");
    private static final boolean TRACE = Boolean.getBoolean("countryroads.traceFallback");
    private static final boolean TRACE_PLANS = Boolean.getBoolean("countryroads.tracePlans");
    private static final long TRACE_T0 = System.nanoTime();
    private static final int REGION_SHIFT = 9;
    private static final Map<ServerLevel, RoadNetwork> NETWORKS = new ConcurrentHashMap<>();
    private static final AtomicInteger THREADS = new AtomicInteger();
    public static final int PLAN_THREADS = io.github.profetgit.countryroads.plan.Workers.planners();
    /**
     * Planner pool, most urgent work first (first-come let far requests and speculation queue ahead of the chunks
     * around a player). Lower rank first: {@link #RANK_URGENT} for chunks the server thread waits on, then the ticket
     * level of a gated chunk (vanilla's own order) or the chunk distance to the nearest player, {@link #RANK_NONE}
     * without either, {@link #RANK_PREFETCH} and up for planning ahead. -Dcountryroads.fifo=true = first-come.
     */
    private static final java.util.concurrent.ThreadPoolExecutor POOL = Workers.pool(PLAN_THREADS,
        Boolean.getBoolean("countryroads.fifo") ? new java.util.concurrent.LinkedBlockingQueue<>()
            : new java.util.concurrent.PriorityBlockingQueue<Runnable>(64, (a, b) -> {
                int c = Long.compare(Ranked.rank(a), Ranked.rank(b));
                return c != 0 ? c : Long.compare(Ranked.seq(a), Ranked.seq(b));
            }), Workers.factory(() -> "CountryRoads-planner-" + THREADS.incrementAndGet()));
    static final long RANK_NONE = 100_000, RANK_PREFETCH = 1_000_000;
    private static final AtomicLong SEQ = new AtomicLong();
    /** Rank of the request this thread is making (plan() and the dependencies it pulls in inherit it). */
    private static final ThreadLocal<long[]> ASKING = ThreadLocal.withInitial(() -> new long[]{RANK_NONE});

    private record Ranked(long rank, long seq, Runnable task) implements Runnable {
        public void run() {
            task.run();
        }
        static long rank(Runnable r) { return r instanceof Ranked k ? k.rank : RANK_NONE; }
        static long seq(Runnable r) { return r instanceof Ranked k ? k.seq : 0; }
    }

    /**
     * Readiness lookups of the chunk gates (which roads can come near a chunk, then asking for their plans): quick
     * after a region's first lookup, so they get their own threads instead of queueing among the plans they ask for.
     */
    private static final java.util.concurrent.ThreadPoolExecutor GATES = Workers.pool(Integer.getInteger("countryroads.gateThreads", 2),
        new java.util.concurrent.PriorityBlockingQueue<Runnable>(64, (a, b) -> {
            int c = Long.compare(Ranked.rank(a), Ranked.rank(b));
            return c != 0 ? c : Long.compare(Ranked.seq(a), Ranked.seq(b));
        }), Workers.factory(() -> "CountryRoads-gate-" + THREADS.incrementAndGet()));

    private static void gate(long rank, Runnable r) {
        GATES.execute(new Ranked(rank, SEQ.incrementAndGet(), r));
    }

    private static void submit(long rank, Runnable r) {
        POOL.execute(new Ranked(rank, SEQ.incrementAndGet(), r));
    }

    /** Plans waiting in the pool (their dependencies done): a more urgent request queues them again at its rank. */
    private final ConcurrentHashMap<Edge, Runnable> queuedWork = new ConcurrentHashMap<>();

    /** Most urgent rank any request gave the edge so far. */
    private final ConcurrentHashMap<Edge, Long> ranks = new ConcurrentHashMap<>();

    private java.util.concurrent.Executor rankedBy(Edge e) {
        return r -> submit(ranks.getOrDefault(e, RANK_NONE), r);
    }

    /** Overworld player chunk positions, refreshed every server tick ({@link Prefetch}). */
    static volatile long[] players = new long[0];

    /** Chessboard chunk distance from the nearest player (RANK_NONE without players). */
    public static long rankFor(int cx, int cz) {
        long best = RANK_NONE;
        for (long p : players) best = Math.min(best, Math.max(Math.abs(ChunkPos.getX(p) - cx), Math.abs(ChunkPos.getZ(p) - cz)));
        return best;
    }
    private final java.util.Set<Long> warmed = ConcurrentHashMap.newKeySet();

    public final ServerLevel level;
    /** MAX_EDGE, RNG_MAX and DEST_MAX, or the world's shorter road reach (Config.Gen.roadReach). */
    public final int maxEdge, rngMax, destMax;
    public final VillageOracle oracle;
    /** Structures of #countryroads:destinations (revision 4 on), each joined to its nearest village by one branch road; null when none can generate. */
    public final VillageOracle destinations;
    /** The farthest a destination's branch road reaches for a village. */
    public static final int DEST_MAX = Integer.getInteger("countryroads.destMax", RNG_MAX);
    private final ConcurrentHashMap<VillageOracle.Village, java.util.Optional<Edge>> destEdge = new ConcurrentHashMap<>();
    /** Other structures roads keep out of; null with -Dcountryroads.structures=false (the old behaviour). */
    public final io.github.profetgit.countryroads.world.StructureOracle structures;
    public final TerrainSampler terrain;
    private final Planner planner;
    public final Camps camps;
    private final ConcurrentHashMap<Edge, CompletableFuture<EdgePlan>> plans = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, List<Edge>> regionEdges = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, List<Edge>> regionPrimary = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Edge, Boolean> primary = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Edge, CompletableFuture<EdgePlan>> gated = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Edge, CompletableFuture<Edge>> fallbackOf = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, ChunkMask> masks = new ConcurrentHashMap<>();
    /** A chunk with road on it holds about 20 KB: only the latest are kept (they are cheap to build again from the plans). */
    private static final int MAX_ROAD_MASKS = 2048;
    private final java.util.concurrent.ConcurrentLinkedQueue<Long> roadMasks = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final java.util.concurrent.atomic.AtomicInteger roadMaskCount = new java.util.concurrent.atomic.AtomicInteger();
    public final AtomicLong waitNanos = new AtomicLong(), routeNanos = new AtomicLong();
    public final AtomicInteger routed = new AtomicInteger(), failed = new AtomicInteger();

    private RoadNetwork(ServerLevel level) {
        this.level = level;
        int reach = io.github.profetgit.countryroads.Config.world().roadReach;
        this.maxEdge = Math.min(MAX_EDGE, reach);
        this.rngMax = Math.min(RNG_MAX, reach);
        this.destMax = Math.min(DEST_MAX, reach);
        this.oracle = new VillageOracle(level, Set.of());
        VillageOracle d = io.github.profetgit.countryroads.Config.world().revision >= 4 ? new VillageOracle(level, Set.of(), true) : null;
        this.destinations = d != null && d.setCount() > 0 ? d : null;
        this.terrain = TerrainSampler.shared(level);
        this.camps = new Camps(level, terrain);
        this.planner = new Planner(terrain, oracle, camps);
        this.structures = "false".equals(System.getProperty("countryroads.structures")) || io.github.profetgit.countryroads.Config.world().revision < 1 ? null
            : new io.github.profetgit.countryroads.world.StructureOracle(level, Set.of());
        this.planner.structures = structures;
        this.planner.revision = io.github.profetgit.countryroads.Config.world().revision;
        this.planner.bridges = io.github.profetgit.countryroads.Config.world().bridges;
        this.planner.variety = io.github.profetgit.countryroads.Config.world().roadVariety;
    }

    /**
     * How far around a chunk structure boxes are collected: a bridge column goes with the road's middle beside it, which
     * may lie a road's reach away, and a box cuts up to its margin past itself.
     */
    public static final int STRUCT_REACH = (int) EdgePlan.REACH + 3;

    /** Piece boxes of predicted structures that reach into this chunk (STRUCT_REACH blocks around it). */
    public List<net.minecraft.world.level.levelgen.structure.BoundingBox> structureBoxes(int cx, int cz) {
        if (structures == null) return List.of();
        List<net.minecraft.world.level.levelgen.structure.BoundingBox> out = new ArrayList<>();
        int x0 = (cx << 4) - STRUCT_REACH, z0 = (cz << 4) - STRUCT_REACH, x1 = (cx << 4) + 15 + STRUCT_REACH, z1 = (cz << 4) + 15 + STRUCT_REACH;
        int reach = planner.revision >= 5 ? 9 : 6;
        for (var s : structures.find(cx - reach, cz - reach, cx + reach, cz + reach, false))
            for (var b : s.boxes())
                if (b.maxX() >= x0 && b.minX() <= x1 && b.maxZ() >= z0 && b.minZ() <= z1) out.add(b);
        return out;
    }

    /** Dev: no roads at all (a control for timing tests). */
    private static final boolean OFF = Boolean.getBoolean("countryroads.off");

    /** null outside the overworld, when the world has no villages, or (revision 7) has structures switched off. */
    public static RoadNetwork get(ServerLevel level) {
        if (OFF || level.dimension() != Level.OVERWORLD) return null;
        // revision 7: no villages will ever generate in a world made without structures, so no roads between them
        if (io.github.profetgit.countryroads.Config.world().revision >= 7 && !io.github.profetgit.countryroads.world.GenCompat.structuresOn(level)) return null;
        RoadNetwork n = NETWORKS.computeIfAbsent(level, RoadNetwork::new);
        return n.oracle.setCount() == 0 ? null : n;
    }

    public static java.util.concurrent.Executor executor() {
        return POOL;
    }

    /** The server stopped: the next world (another one, or this one reopened in the same game) starts clean. */
    public static void clear() {
        NETWORKS.clear();
        io.github.profetgit.countryroads.world.BrokenStructures.clear();
    }

    /** This network's world is closing (its sampler refuses samples): failures from now on are that, not errors. */
    private boolean closing() {
        return terrain.closed();
    }

    /** RNG edges, then the fallback candidates, whose road can come near the region. */
    public List<Edge> edgesInRegion(int rx, int rz) {
        List<Edge> e = regionEdges.get(ChunkPos.pack(rx, rz));
        if (e != null) return e;
        List<Edge> out = new ArrayList<>(primaryInRegion(rx, rz));
        if (FALLBACKS) out.addAll(fallbackCandidates(rx, rz));
        out.addAll(destinationEdges(rx, rz));
        e = List.copyOf(out);
        List<Edge> prev = regionEdges.putIfAbsent(ChunkPos.pack(rx, rz), e);
        return prev != null ? prev : e;
    }

    private List<Edge> primaryInRegion(int rx, int rz) {
        return regionPrimary.computeIfAbsent(ChunkPos.pack(rx, rz), k -> computeRegion(rx, rz));
    }

    private List<Edge> computeRegion(int rx, int rz) {
        int x0 = rx << REGION_SHIFT, z0 = rz << REGION_SHIFT, x1 = x0 + (1 << REGION_SHIFT) - 1, z1 = z0 + (1 << REGION_SHIFT) - 1;
        int reach = (int) (maxEdge * Planner.ELLIPSE) + 64;
        int far = reach + maxEdge;
        List<VillageOracle.Village> all = oracle.find((x0 - far) >> 4, (z0 - far) >> 4, (x1 + far) >> 4, (z1 + far) >> 4);
        // RNG edges are decided among the villages their own reach could see (the window of a network without links)
        int rngReach = (int) (rngMax * Planner.ELLIPSE) + 64, rngFar = rngReach + rngMax;
        List<VillageOracle.Village> rngAll = rngFar >= far ? all : all.stream().filter(v -> v.pos().getX() >= x0 - rngFar && v.pos().getX() <= x1 + rngFar
            && v.pos().getZ() >= z0 - rngFar && v.pos().getZ() <= z1 + rngFar).toList();
        List<VillageOracle.Village> near = all.stream().filter(v -> v.pos().getX() >= x0 - reach && v.pos().getX() <= x1 + reach
            && v.pos().getZ() >= z0 - reach && v.pos().getZ() <= z1 + reach).toList();
        List<Edge> out = new ArrayList<>();
        for (int i = 0; i < near.size(); i++) {
            for (int j = i + 1; j < near.size(); j++) {
                Edge e = Edge.of(near.get(i), near.get(j));
                long d2 = d2(e.a(), e.b());
                if (d2 > (long) maxEdge * maxEdge) continue;
                double d = Math.sqrt(d2);
                double f = Planner.ellipse(d), minor = d / 2 * Math.sqrt(f * f - 1) + 32;
                if (!boxSegmentWithin(x0, z0, x1, z1, e, minor)) continue;
                if (d2 > (long) rngMax * rngMax ? !isLink(e) : !relativeNeighbours(e, d2, rngAll)) continue;
                out.add(e);
            }
        }
        return List.copyOf(out);
    }

    /**
     * A planned edge (not a fallback): an RNG edge within RNG_MAX (no village closer to both ends than they are to each
     * other), or a link between clusters of villages: within MAX_EDGE, and the two ends not joined by pairs that are all
     * shorter (the edge is in the minimum spanning tree). Links keep far groups connected without every long RNG edge
     * between them, each of which a chunk would have to wait for.
     */
    public boolean isPrimary(Edge e) {
        if (e.a().destination() || e.b().destination()) return e.equals(destinationEdge(e.a().destination() ? e.a() : e.b()));
        Boolean b = primary.get(e);
        if (b != null) return b;
        long d2 = d2(e.a(), e.b());
        boolean r = false;
        if (d2 <= (long) rngMax * rngMax) {
            int d = (int) Math.ceil(Math.sqrt(d2)) + 16;
            int mx = (e.a().pos().getX() + e.b().pos().getX()) >> 1, mz = (e.a().pos().getZ() + e.b().pos().getZ()) >> 1;
            r = relativeNeighbours(e, d2, oracle.find((mx - d) >> 4, (mz - d) >> 4, (mx + d) >> 4, (mz + d) >> 4));
        } else if (d2 <= (long) maxEdge * maxEdge) {
            r = isLink(e);
        }
        primary.put(e, r);
        return r;
    }

    /** The name signposts give this village (or destination). */
    public String villageName(VillageOracle.Village v) {
        return planner.endName(v);
    }

    /** The branch road of a destination: to its nearest village within DEST_MAX (null: none that close). */
    public Edge destinationEdge(VillageOracle.Village d) {
        return destEdge.computeIfAbsent(d, k -> {
            int x = d.pos().getX(), z = d.pos().getZ();
            VillageOracle.Village best = null;
            for (var v : oracle.find((x - destMax) >> 4, (z - destMax) >> 4, (x + destMax) >> 4, (z + destMax) >> 4)) {
                long dv = d2(d, v);
                if (dv > (long) destMax * destMax) continue;
                if (best == null || dv < d2(d, best) || dv == d2(d, best) && v.key() < best.key()) best = v;
            }
            return java.util.Optional.ofNullable(best == null ? null : Edge.of(d, best));
        }).orElse(null);
    }

    /** Branch roads of the destinations whose road can come near the region (after every village road, so their order is unchanged). */
    private List<Edge> destinationEdges(int rx, int rz) {
        if (destinations == null) return List.of();
        int x0 = rx << REGION_SHIFT, z0 = rz << REGION_SHIFT, x1 = x0 + (1 << REGION_SHIFT) - 1, z1 = z0 + (1 << REGION_SHIFT) - 1;
        int reach = (int) (destMax * Planner.ELLIPSE) + 64;
        List<Edge> out = new ArrayList<>();
        for (var d : destinations.find((x0 - reach) >> 4, (z0 - reach) >> 4, (x1 + reach) >> 4, (z1 + reach) >> 4)) {
            Edge e = destinationEdge(d);
            if (e == null) continue;
            double dd = e.length(), f = Planner.ellipse(dd), minor = dd / 2 * Math.sqrt(f * f - 1) + 32;
            if (boxSegmentWithin(x0, z0, x1, z1, e, minor)) out.add(e);
        }
        return out;
    }

    /** No chain of shorter pairs (within twice the edge's length of its middle) joins the ends: the edge is in the spanning tree. */
    private boolean isLink(Edge e) {
        int d = 2 * (int) Math.ceil(Math.sqrt(d2(e.a(), e.b()))) + 16;
        int mx = (e.a().pos().getX() + e.b().pos().getX()) >> 1, mz = (e.a().pos().getZ() + e.b().pos().getZ()) >> 1;
        List<VillageOracle.Village> all = oracle.find((mx - d) >> 4, (mz - d) >> 4, (mx + d) >> 4, (mz + d) >> 4);
        java.util.ArrayDeque<VillageOracle.Village> queue = new java.util.ArrayDeque<>();
        java.util.Set<VillageOracle.Village> seen = new java.util.HashSet<>();
        queue.add(e.a());
        seen.add(e.a());
        while (!queue.isEmpty()) {
            VillageOracle.Village u = queue.poll();
            for (VillageOracle.Village v : all) {
                if (seen.contains(v) || !shorter(Edge.of(u, v), e)) continue;
                if (v.equals(e.b())) return false;
                seen.add(v);
                queue.add(v);
            }
        }
        return true;
    }

    /** Pairs that are not RNG edges, within MAX_EDGE, whose road can come near the region and that some RNG edge could fall back to. */
    private List<Edge> fallbackCandidates(int rx, int rz) {
        int x0 = rx << REGION_SHIFT, z0 = rz << REGION_SHIFT, x1 = x0 + (1 << REGION_SHIFT) - 1, z1 = z0 + (1 << REGION_SHIFT) - 1;
        int reach = (int) (rngMax * Planner.ELLIPSE) + 64;
        List<VillageOracle.Village> near = oracle.find((x0 - reach) >> 4, (z0 - reach) >> 4, (x1 + reach) >> 4, (z1 + reach) >> 4);
        List<Edge> out = new ArrayList<>();
        for (int i = 0; i < near.size(); i++) {
            for (int j = i + 1; j < near.size(); j++) {
                Edge e = Edge.of(near.get(i), near.get(j));
                long d2 = d2(e.a(), e.b());
                if (d2 > (long) rngMax * rngMax) continue;
                double dd = Math.sqrt(d2), f = Planner.ellipse(dd), minor = dd / 2 * Math.sqrt(f * f - 1) + 32;
                if (!boxSegmentWithin(x0, z0, x1, z1, e, minor) || isPrimary(e) || owners(e).isEmpty()) continue;
                out.add(e);
            }
        }
        return out;
    }

    /** RNG edges this pair could stand in for: those at either of its villages. */
    private List<Edge> owners(Edge f) {
        List<Edge> out = new ArrayList<>();
        for (VillageOracle.Village end : new VillageOracle.Village[]{f.a(), f.b()})
            for (VillageOracle.Village o : within(end, rngMax)) {
                if (o.equals(end)) continue;
                Edge e = Edge.of(end, o);
                if (!e.equals(f) && !out.contains(e) && isPrimary(e)) out.add(e);
            }
        return out;
    }

    private List<VillageOracle.Village> within(VillageOracle.Village c, int r) {
        int x = c.pos().getX(), z = c.pos().getZ();
        List<VillageOracle.Village> out = new ArrayList<>();
        for (var v : oracle.find((x - r) >> 4, (z - r) >> 4, (x + r) >> 4, (z + r) >> 4))
            if (d2(c, v) <= (long) r * r) out.add(v);
        return out;
    }

    /** Built (non-null plan) only when one of its owners failed and picked it. */
    private CompletableFuture<EdgePlan> gatedPlan(Edge f) {
        CompletableFuture<EdgePlan> g = gated.get(f);
        if (g != null) return g;
        List<CompletableFuture<Edge>> picks = new ArrayList<>();
        for (Edge o : owners(f)) picks.add(fallbackFor(o));
        g = CompletableFuture.allOf(picks.toArray(CompletableFuture[]::new)).thenCompose(v -> {
            for (var p : picks) if (f.equals(p.join())) return planRaw(f);
            return CompletableFuture.completedFuture(null);
        });
        CompletableFuture<EdgePlan> prev = gated.putIfAbsent(f, g);
        return prev != null ? prev : g;
    }

    /**
     * The edge built instead of a failed RNG edge, or null (it routed, or its villages are joined by other routed RNG
     * roads among the villages within MAX_EDGE of its ends, or nothing routes).
     */
    private CompletableFuture<Edge> fallbackFor(Edge e) {
        CompletableFuture<Edge> f = fallbackOf.get(e);
        if (f != null) return f;
        CompletableFuture<Edge> mine = new CompletableFuture<>();
        CompletableFuture<Edge> prev = fallbackOf.putIfAbsent(e, mine);
        if (prev != null) return prev;
        planRaw(e).thenComposeAsync(p -> p != null ? CompletableFuture.completedFuture((Edge) null) : pickFallback(e), rankedBy(e)).whenComplete((r, err) -> {
            if (err != null && !closing()) CountryRoads.LOG.error("Fallback for road {} failed", e, err);
            mine.complete(err != null ? null : r);
        });
        return mine;
    }

    private CompletableFuture<Edge> pickFallback(Edge e) {
        List<VillageOracle.Village> group = new ArrayList<>(within(e.a(), rngMax));
        for (var v : within(e.b(), rngMax)) if (!group.contains(v)) group.add(v);
        List<Edge> local = new ArrayList<>();
        for (int i = 0; i < group.size(); i++)
            for (int j = i + 1; j < group.size(); j++) {
                Edge d = Edge.of(group.get(i), group.get(j));
                if (!d.equals(e) && isPrimary(d)) local.add(d);
            }
        List<CompletableFuture<EdgePlan>> fs = new ArrayList<>();
        for (Edge d : local) fs.add(planRaw(d));
        return CompletableFuture.allOf(fs.toArray(CompletableFuture[]::new)).thenCompose(v -> {
            Map<VillageOracle.Village, VillageOracle.Village> parent = new java.util.HashMap<>();
            for (var g : group) parent.put(g, g);
            for (int i = 0; i < local.size(); i++) if (fs.get(i).join() != null) union(parent, local.get(i).a(), local.get(i).b());
            VillageOracle.Village ra = root(parent, e.a()), rb = root(parent, e.b());
            if (ra.equals(rb)) {
                if (TRACE) CountryRoads.LOG.info("CR-FALLBACK joined {} -> {} by {} local roads", e.a().pos().toShortString(), e.b().pos().toShortString(), local.size());
                return CompletableFuture.completedFuture(null);
            }
            List<Edge> cand = new ArrayList<>();
            for (var w : group) {
                for (VillageOracle.Village end : new VillageOracle.Village[]{e.a(), e.b()}) {
                    VillageOracle.Village other = end.equals(e.a()) ? rb : ra;
                    if (w.equals(end) || !root(parent, w).equals(other)) continue;
                    Edge c = Edge.of(end, w);
                    if (c.equals(e) || cand.contains(c) || d2(end, w) > (long) rngMax * rngMax || isPrimary(c)) continue;
                    cand.add(c);
                }
            }
            cand.sort((p, q) -> shorter(p, q) ? -1 : shorter(q, p) ? 1 : 0);
            return tryFallbacks(e, cand, 0);
        });
    }

    private CompletableFuture<Edge> tryFallbacks(Edge e, List<Edge> cand, int i) {
        if (i >= Math.min(cand.size(), FALLBACK_TRIES)) {
            if (!cand.isEmpty() || TRACE) CountryRoads.LOG.info("CR-FALLBACK none for {} after {} of {} candidates", e, i, cand.size());
            return CompletableFuture.completedFuture(null);
        }
        Edge c = cand.get(i);
        return planRaw(c).thenCompose(p -> {
            if (p == null) return tryFallbacks(e, cand, i + 1);
            CountryRoads.LOG.info("CR-FALLBACK {} -> {} for {} (try {})", c.a().pos().toShortString(), c.b().pos().toShortString(), e, i + 1);
            return CompletableFuture.completedFuture(c);
        });
    }

    private static VillageOracle.Village root(Map<VillageOracle.Village, VillageOracle.Village> parent, VillageOracle.Village v) {
        while (!parent.get(v).equals(v)) v = parent.get(v);
        return v;
    }

    private static void union(Map<VillageOracle.Village, VillageOracle.Village> parent, VillageOracle.Village a, VillageOracle.Village b) {
        VillageOracle.Village ra = root(parent, a), rb = root(parent, b);
        if (ra.equals(rb)) return;
        if (ra.key() < rb.key()) parent.put(rb, ra);
        else parent.put(ra, rb);
    }

    private static boolean relativeNeighbours(Edge e, long d2, List<VillageOracle.Village> all) {
        for (VillageOracle.Village c : all) {
            if (c.equals(e.a()) || c.equals(e.b())) continue;
            if (Math.max(d2(e.a(), c), d2(e.b(), c)) < d2) return false;
        }
        return true;
    }

    private static long d2(VillageOracle.Village a, VillageOracle.Village b) {
        long dx = a.pos().getX() - b.pos().getX(), dz = a.pos().getZ() - b.pos().getZ();
        return dx * dx + dz * dz;
    }

    /**
     * True when the box is within limit of the edge's straight line (sampled 33 times, less 1/64 of its length). Most
     * edges are far from the box: the segment's own bounding box rules them out without walking it.
     */
    private static boolean boxSegmentWithin(int x0, int z0, int x1, int z1, Edge e, double limit) {
        double ax = e.a().pos().getX(), az = e.a().pos().getZ(), bx = e.b().pos().getX(), bz = e.b().pos().getZ();
        double reach = limit + Math.sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az)) / 64;
        if (reach < 0) return false;
        double r2 = reach * reach;
        double gx = Math.max(Math.max(x0 - Math.max(ax, bx), 0), Math.min(ax, bx) - x1), gz = Math.max(Math.max(z0 - Math.max(az, bz), 0), Math.min(az, bz) - z1);
        if (gx * gx + gz * gz > r2) return false;
        for (int k = 0; k <= 32; k++) {
            double t = k / 32.0, px = ax + (bx - ax) * t, pz = az + (bz - az) * t;
            double dx = Math.max(Math.max(x0 - px, 0), px - x1), dz = Math.max(Math.max(z0 - pz, 0), pz - z1);
            if (dx * dx + dz * dz <= r2) return true;
        }
        return false;
    }

    /**
     * Plans the road. Roads leaving a village in a similar direction share a trunk: the shorter ones are planned first
     * and the longer road follows them. The order comes from the village layout alone, so it is the same in every run.
     */
    public CompletableFuture<EdgePlan> plan(Edge e) {
        return isPrimary(e) ? planRaw(e) : gatedPlan(e);
    }

    private CompletableFuture<EdgePlan> planRaw(Edge e) {
        long asking = ASKING.get()[0];
        Long had = ranks.get(e);
        if (had == null || asking < had) ranks.merge(e, asking, Math::min);
        CompletableFuture<EdgePlan> f = plans.get(e);
        if (f != null) {
            if (had != null && asking < had) {
                Runnable queued = queuedWork.get(e);
                if (queued != null) submit(asking, queued);
                for (Edge d : trunkDeps(e)) planRaw(d);
            }
            return f;
        }
        List<CompletableFuture<EdgePlan>> deps = new ArrayList<>();
        for (Edge d : trunkDeps(e)) deps.add(planRaw(d));
        CompletableFuture<EdgePlan> mine = new CompletableFuture<>();
        CompletableFuture<EdgePlan> prev = plans.putIfAbsent(e, mine);
        if (prev != null) return prev;
        long asked = System.nanoTime();
        long[] depsDone = new long[1];
        if (TRACE_PLANS) CompletableFuture.allOf(deps.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> depsDone[0] = System.nanoTime());
        Runnable work = () -> {
            List<EdgePlan> trunks = new ArrayList<>();
            for (var d : deps) {
                EdgePlan p = d.getNow(null);
                if (p != null) trunks.add(p);
            }
            long began = TRACE_PLANS ? System.nanoTime() : 0;
            mine.complete(planWithRetries(e, trunks));
            if (TRACE_PLANS) CountryRoads.LOG.info("CR-PLANTIME {} -> {} len={} deps={} rank={}/{} queuedMs={} depWaitMs={} runMs={} at={}", e.a().pos().toShortString(), e.b().pos().toShortString(),
                (int) e.length(), deps.size(), asking, ranks.get(e), (began - Math.max(asked, depsDone[0])) / 1_000_000, (Math.max(asked, depsDone[0]) - asked) / 1_000_000,
                (System.nanoTime() - began) / 1_000_000, (System.nanoTime() - TRACE_T0) / 1_000_000);
        };
        CompletableFuture.allOf(deps.toArray(CompletableFuture[]::new)).whenComplete((v, err) -> {
            // queued once per rank it is asked at; whichever copy the pool reaches first runs it
            java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
            Runnable once = () -> {
                if (!claimed.compareAndSet(false, true)) return;
                queuedWork.remove(e);
                work.run();
            };
            queuedWork.put(e, once);
            submit(ranks.getOrDefault(e, RANK_NONE), once);
        });
        return mine;
    }

    private EdgePlan planWithRetries(Edge k, List<EdgePlan> trunks) {
        // planning is deterministic, so a transient failure (a race inside vanilla) is simply tried again
        for (int attempt = 1; ; attempt++) {
            try {
                EdgePlan p = planner.plan(k, trunks);
                if (p == null) failed.incrementAndGet();
                else {
                    routed.incrementAndGet();
                    routeNanos.addAndGet(p.routeNanos);
                }
                return p;
            } catch (Throwable t) {
                if (closing()) return null;
                if (attempt >= 3) {
                    CountryRoads.LOG.error("Planning road {} failed", k, t);
                    failed.incrementAndGet();
                    return null;
                }
                CountryRoads.LOG.warn("Planning road {} failed ({}), retrying", k, t.toString());
            }
        }
    }


    /**
     * The roads this one may share the way with: shorter RNG roads that start at one of its villages, or whose straight
     * line passes within 48 blocks of its own. They are planned first; this road snaps onto them where it runs alongside.
     * A fallback road takes such RNG roads of any length.
     */
    public List<Edge> trunkDeps(Edge e) {
        List<Edge> out = new ArrayList<>();
        java.util.Set<Edge> seen = new java.util.HashSet<>();
        // a fallback may follow RNG roads of any length: those never wait on a fallback, so no cycle
        boolean anyLength = !isPrimary(e) || e.a().destination() || e.b().destination();
        for (VillageOracle.Village v : new VillageOracle.Village[]{e.a(), e.b()}) {
            for (Edge d : primaryInRegion(v.pos().getX() >> REGION_SHIFT, v.pos().getZ() >> REGION_SHIFT)) {
                if (d.equals(e) || !seen.add(d) || !anyLength && !shorter(d, e)) continue;
                boolean shares = d.a().equals(v) || d.b().equals(v) || d.a().equals(e.a()) || d.a().equals(e.b()) || d.b().equals(e.a()) || d.b().equals(e.b());
                if (shares || segmentDistance(d, e) < 48) out.add(d);
            }
        }
        out.sort((p, q) -> shorter(p, q) ? -1 : shorter(q, p) ? 1 : 0);
        return out;
    }

    private static double segmentDistance(Edge p, Edge q) {
        double best = Double.MAX_VALUE;
        for (int k = 0; k <= 24; k++) {
            double t = k / 24.0;
            double px = p.a().pos().getX() + (p.b().pos().getX() - p.a().pos().getX()) * t, pz = p.a().pos().getZ() + (p.b().pos().getZ() - p.a().pos().getZ()) * t;
            double ax = q.a().pos().getX(), az = q.a().pos().getZ(), bx = q.b().pos().getX(), bz = q.b().pos().getZ();
            double dx = bx - ax, dz = bz - az, len2 = dx * dx + dz * dz;
            double u = len2 == 0 ? 0 : Math.clamp(((px - ax) * dx + (pz - az) * dz) / len2, 0, 1);
            best = Math.min(best, Math.hypot(ax + u * dx - px, az + u * dz - pz));
        }
        return best;
    }

    private static boolean shorter(Edge p, Edge q) {
        long dp = d2(p.a(), p.b()), dq = d2(q.a(), q.b());
        if (dp != dq) return dp < dq;
        int c = Long.compare(p.a().key(), q.a().key());
        return c != 0 ? c < 0 : p.b().key() < q.b().key();
    }

    /**
     * Plans ahead of the players, off the server thread's critical path: the roads of the nearest region within PREFETCH
     * regions of a viewer (or of where it will be in LOOKAHEAD seconds) that no one has asked for yet. One region per
     * call, and only while the planner queue is short, so chunks asking for plans are never stuck behind speculation.
     * viewers: {x, z, vx, vz} in blocks and blocks per second.
     */
    public void prefetch(List<double[]> viewers) {
        if (POOL.getQueue().size() > 1 || viewers.isEmpty()) return;
        long best = 0;
        double bestD = Double.MAX_VALUE;
        for (double[] v : viewers) {
            double ax = v[0] + Math.clamp(v[2] * LOOKAHEAD, -1500, 1500), az = v[1] + Math.clamp(v[3] * LOOKAHEAD, -1500, 1500);
            for (int c = 0; c < 2; c++) {
                int rx0 = (int) Math.floor((c == 0 ? v[0] : ax)) >> REGION_SHIFT, rz0 = (int) Math.floor((c == 0 ? v[1] : az)) >> REGION_SHIFT;
                for (int dx = -PREFETCH; dx <= PREFETCH; dx++)
                    for (int dz = -PREFETCH; dz <= PREFETCH; dz++) {
                        long key = ChunkPos.pack(rx0 + dx, rz0 + dz);
                        if (warmed.contains(key)) continue;
                        double d = Math.hypot(((rx0 + dx) + 0.5) * 512 - v[0], ((rz0 + dz) + 0.5) * 512 - v[1]);
                        if (d < bestD) {
                            bestD = d;
                            best = key;
                        }
                    }
            }
        }
        if (bestD == Double.MAX_VALUE || !warmed.add(best)) return;
        int rx = ChunkPos.getX(best), rz = ChunkPos.getZ(best);
        long rank = RANK_PREFETCH + (long) (bestD / 16);
        submit(rank, () -> {
            try {
                if (RegionFiles.full(level, rx, rz)) return;
                long[] asking = ASKING.get();
                long was = asking[0];
                asking[0] = rank;
                try {
                    for (Edge e : edgesInRegion(rx, rz)) plan(e);
                } finally {
                    asking[0] = was;
                }
            } catch (Throwable t) {
                if (!closing()) CountryRoads.LOG.warn("Prefetch of region {},{} failed: {}", rx, rz, t.toString());
            }
        });
    }

    private static final int PREFETCH = Integer.getInteger("countryroads.prefetchRegions", 2);
    private static final double LOOKAHEAD = 15;
    public static final boolean PREFETCH_ON = !Boolean.getBoolean("countryroads.noPrefetch");

    /** The plan futures of the roads that can come near this chunk, asked for at the chunk's rank (never blocks on a plan). */
    private List<CompletableFuture<EdgePlan>> pendingNear(int cx, int cz, int margin) {
        return pendingNear(cx, cz, margin, rankFor(cx, cz));
    }

    private List<CompletableFuture<EdgePlan>> pendingNear(int cx, int cz, int margin, long rank) {
        int bx = cx << 4, bz = cz << 4;
        long[] asking = ASKING.get();
        long was = asking[0];
        asking[0] = Math.min(was, rank);
        try {
            List<CompletableFuture<EdgePlan>> pending = new ArrayList<>();
            for (Edge e : edgesInRegion(bx >> REGION_SHIFT, bz >> REGION_SHIFT)) {
                double d = e.length();
                double f = Planner.ellipse(d), minor = d / 2 * Math.sqrt(f * f - 1) + margin;
                if (boxSegmentWithin(bx, bz, bx + 15, bz + 15, e, minor)) pending.add(plan(e));
            }
            return pending;
        } finally {
            asking[0] = was;
        }
    }

    private static CompletableFuture<Void> allDone(List<? extends CompletableFuture<?>> fs) {
        return CompletableFuture.allOf(fs.toArray(CompletableFuture[]::new)).handle((v, err) -> null);
    }

    /**
     * Completes (never exceptionally) once {@link #mask} of these chunks would no longer block: every plan the masks
     * read is done. The village and edge lookups that come first run on the planner pool too, so the calling thread is
     * never held. Chunks that are cached already complete at once.
     */
    public CompletableFuture<Void> masksReady(long[] chunks, long rank) {
        List<CompletableFuture<Void>> all = new ArrayList<>();
        for (long key : chunks) {
            if (masks.containsKey(key)) continue;
            int cx = ChunkPos.getX(key), cz = ChunkPos.getZ(key);
            CompletableFuture<Void> one = new CompletableFuture<>();
            gate(rank, () -> {
                try {
                    List<CompletableFuture<EdgePlan>> near = pendingNear(cx, cz, 60, rank);
                    allDone(near).thenCompose(v -> {
                        boolean fields = false;
                        for (var f : near) {
                            EdgePlan p = f.getNow(null);
                            if (p != null) for (Field fl : p.fields) fields |= fl.nearChunk(cx, cz);
                        }
                        return fields ? allDone(pendingNear(cx, cz, 180, rank)) : CompletableFuture.<Void>completedFuture(null);
                    }).whenComplete((v, err) -> gate(rank, () -> {
                        // built here, so the generation step only reads it
                        try {
                            mask(cx, cz);
                        } catch (Throwable t) {
                            if (!closing()) CountryRoads.LOG.warn("Road data for chunk {},{} failed: {}", cx, cz, t.toString());
                        } finally {
                            one.complete(null);
                        }
                    }));
                } catch (Throwable t) {
                    if (!closing()) CountryRoads.LOG.warn("Road readiness for chunk {},{} failed: {}", cx, cz, t.toString());
                    one.complete(null);
                }
            });
            all.add(one);
        }
        return all.isEmpty() ? CompletableFuture.completedFuture(null) : allDone(all);
    }

    static final long RANK_URGENT = -1;
    private final ConcurrentHashMap<Long, Long> urgentAt = new ConcurrentHashMap<>();

    /**
     * Plans the chunks within 2 of this one need, asked for at the most urgent rank (queued ones are queued again at
     * it). At most once a second per chunk. False when it was asked for within the last second.
     */
    boolean urgent(int cx, int cz) {
        long key = ChunkPos.pack(cx, cz), now = System.nanoTime();
        Long was = urgentAt.put(key, now);
        if (was != null && now - was < 1_000_000_000L) return false;
        if (urgentAt.size() > 4096) urgentAt.clear();
        gate(RANK_URGENT, () -> {
            try {
                for (int dx = -2; dx <= 2; dx++)
                    for (int dz = -2; dz <= 2; dz++) pendingNear(cx + dx, cz + dz, 80, RANK_URGENT);
            } catch (Throwable t) {
                if (!closing()) CountryRoads.LOG.warn("Urgent plans for chunk {},{} failed: {}", cx, cz, t.toString());
            }
        });
        return true;
    }

    /**
     * Asks for the plans this chunk's road mask will read, at its rank, without waiting for them: called when a new
     * chunk starts generating, so they are planned while its terrain generates (the mask gate asks again at CARVERS).
     * Ranked after every chunk that waits for its plans (a wait asks again at its own rank and moves them up).
     */
    public void askAhead(int cx, int cz, long rank) {
        long r = RANK_NONE + Math.max(0, rank);
        gate(r, () -> {
            try {
                pendingNear(cx, cz, 60, r);
            } catch (Throwable t) {
                if (!closing()) CountryRoads.LOG.warn("Road plans for chunk {},{} failed: {}", cx, cz, t.toString());
            }
        });
    }

    /** Completes (never exceptionally) once {@link #campAt} of this chunk would no longer block. */
    public CompletableFuture<Void> campReady(int cx, int cz, long rank) {
        if (!camps.available()) return CompletableFuture.completedFuture(null);
        CompletableFuture<Void> one = new CompletableFuture<>();
        gate(rank, () -> {
            try {
                allDone(pendingNear(cx, cz, 80, rank)).whenComplete((v, err) -> one.complete(null));
            } catch (Throwable t) {
                one.complete(null);
            }
        });
        return one;
    }

    /** Plans whose road can come near this chunk (blocks until they are ready). */
    public List<EdgePlan> plansNear(int cx, int cz, int margin) {
        List<CompletableFuture<EdgePlan>> pending = pendingNear(cx, cz, margin);
        List<EdgePlan> out = new ArrayList<>();
        long t0 = System.nanoTime();
        boolean blocked = false;
        for (var f : pending) {
            if (!blocked && !f.isDone()) blocked = !Thread.currentThread().getName().startsWith("CountryRoads-");
            EdgePlan p = f.join();
            if (p != null) out.add(p);
        }
        long took = System.nanoTime() - t0;
        waitNanos.addAndGet(took);
        if (blocked) blocked(cx, cz, took);
        return out;
    }

    /** Waits on a road plan by threads that are not ours (generation or server threads): the game stood still there. */
    public static final java.util.concurrent.atomic.LongAdder blockedWaits = new java.util.concurrent.atomic.LongAdder(),
        blockedNanos = new java.util.concurrent.atomic.LongAdder();
    private static final boolean ASSERT_NO_BLOCK = Boolean.getBoolean("countryroads.assertNoBlock");
    private static final java.util.concurrent.atomic.AtomicInteger blockedLogged = new java.util.concurrent.atomic.AtomicInteger();

    private static void blocked(int cx, int cz, long took) {
        blockedWaits.increment();
        blockedNanos.add(took);
        if (!ASSERT_NO_BLOCK || blockedLogged.incrementAndGet() > 200) return;
        StringBuilder at = new StringBuilder();
        StackTraceElement[] st = new Throwable().getStackTrace();
        for (int k = 2, n = 0; k < st.length && n < 5; k++, n++) {
            String cl = st[k].getClassName();
            at.append(' ').append(cl.substring(cl.lastIndexOf('.') + 1)).append('.').append(st[k].getMethodName()).append(':').append(st[k].getLineNumber());
        }
        CountryRoads.LOG.info("CR-BLOCKED {} ms on {} for chunk {},{} @{}", took / 1_000_000, Thread.currentThread().getName(), cx, cz, at);
    }

    /** Edges whose road can come within margin of the block box (the filter plansNear uses), without planning them. */
    public List<Edge> edgesNear(int x0, int z0, int x1, int z1, int margin) {
        java.util.Set<Edge> out = new java.util.LinkedHashSet<>();
        for (int rx = x0 >> REGION_SHIFT; rx <= x1 >> REGION_SHIFT; rx++)
            for (int rz = z0 >> REGION_SHIFT; rz <= z1 >> REGION_SHIFT; rz++)
                for (Edge e : edgesInRegion(rx, rz)) {
                    double f = Planner.ellipse(e.length()), minor = e.length() / 2 * Math.sqrt(f * f - 1) + margin;
                    if (boxSegmentWithin(x0, z0, x1, z1, e, minor)) out.add(e);
                }
        return new ArrayList<>(out);
    }

    /** The plan whose wayside camp starts in this chunk, if any. */
    public EdgePlan campAt(int cx, int cz) {
        if (!camps.available()) return null;
        long key = ChunkPos.pack(cx, cz);
        for (EdgePlan p : plansNear(cx, cz, 80)) if (p.campChunk == key) return p;
        return null;
    }

    /** The roads of this chunk's region are listed, so looking them up does not predict villages on this thread. */
    boolean regionKnown(int cx, int cz) {
        return regionEdges.containsKey(ChunkPos.pack((cx << 4) >> REGION_SHIFT, (cz << 4) >> REGION_SHIFT));
    }

    /** Every plan whose road can come within margin of this chunk is done (asks for the missing ones; never blocks). */
    public boolean plansReady(int cx, int cz, int margin) {
        for (var f : pendingNear(cx, cz, margin)) if (!f.isDone()) return false;
        return true;
    }

    /** The chunk's road data when computing it would not wait on a plan, else null (never blocks on a plan). */
    public ChunkMask maskNow(int cx, int cz) {
        ChunkMask m = masks.get(ChunkPos.pack(cx, cz));
        if (m != null) return m;
        if (!regionKnown(cx, cz)) return null;
        // mask reads plans out to 60 blocks, and out to 180 when a wheat field may reach the chunk (as masksReady)
        boolean fields = false;
        for (var f : pendingNear(cx, cz, 60)) {
            if (!f.isDone()) return null;
            EdgePlan p = f.getNow(null);
            if (p != null) for (Field fl : p.fields) fields |= fl.nearChunk(cx, cz);
        }
        return fields && !plansReady(cx, cz, 180) ? null : mask(cx, cz);
    }

    /** Road data of a chunk; blocks until the plans touching it are ready. */
    public ChunkMask mask(int cx, int cz) {
        long key = ChunkPos.pack(cx, cz);
        ChunkMask m = masks.get(key);
        if (m != null) return m;
        m = maskWith(cx, cz, () -> structureBoxes(cx, cz));
        if (masks.size() > 50_000) {
            masks.clear();
            roadMasks.clear();
            roadMaskCount.set(0);
        }
        if (masks.put(key, m) == null && m != ChunkMask.EMPTY) {
            roadMasks.add(key);
            if (roadMaskCount.incrementAndGet() > MAX_ROAD_MASKS) {
                Long oldest = roadMasks.poll();
                if (oldest != null) {
                    masks.remove(oldest);
                    roadMaskCount.decrementAndGet();
                }
            }
        }
        return m;
    }

    /** mask() with the given structure boxes, uncached (mask itself, and structcheck's gap count). */
    public ChunkMask maskWith(int cx, int cz, java.util.function.Supplier<List<net.minecraft.world.level.levelgen.structure.BoundingBox>> boxes) {
        long key = ChunkPos.pack(cx, cz);
        List<EdgePlan> ready = new ArrayList<>();
        List<EdgePlan> near = plansNear(cx, cz, 60);
        List<Field> fields = fieldsOver(cx, cz, near);
        for (EdgePlan p : near) if (p.touches(key) || hasDecorOrCamp(p, cx, cz) || hasFieldOver(p, cx, cz)) ready.add(p);
        if (ready.isEmpty()) return ChunkMask.EMPTY;
        List<VillageOracle.Footprint> villages = new ArrayList<>();
        for (var v : oracle.find(cx - 12, cz - 12, cx + 12, cz + 12)) villages.add(oracle.footprint(v));
        ChunkMask m = ChunkMask.build(cx, cz, ready, villages, near, fields, boxes.get());
        return m.any() ? m : ChunkMask.EMPTY;
    }

    /**
     * Piece boxes of the villages and other predicted structures that reach into this chunk (2 blocks around it): what
     * worldgen built there, as opposed to a player.
     */
    public List<net.minecraft.world.level.levelgen.structure.BoundingBox> worldgenBoxes(int cx, int cz) {
        List<net.minecraft.world.level.levelgen.structure.BoundingBox> out = new ArrayList<>(structureBoxes(cx, cz));
        int x0 = (cx << 4) - 2, z0 = (cz << 4) - 2, x1 = (cx << 4) + 17, z1 = (cz << 4) + 17;
        for (var v : oracle.find(cx - 12, cz - 12, cx + 12, cz + 12))
            for (var b : oracle.footprint(v).pieces())
                if (b.maxX() >= x0 && b.minX() <= x1 && b.maxZ() >= z0 && b.minZ() <= z1) out.add(b);
        return out;
    }

    /** Street bands of the villages whose streets can reach this chunk (empty when there are none or the feature is off). */
    public List<io.github.profetgit.countryroads.world.StreetBands> streets(int cx, int cz) {
        if (!io.github.profetgit.countryroads.paint.StreetPainter.enabled()) return List.of();
        List<io.github.profetgit.countryroads.world.StreetBands> out = new ArrayList<>();
        int x0 = cx << 4, z0 = cz << 4;
        for (var v : oracle.find(cx - 12, cz - 12, cx + 12, cz + 12)) {
            VillageOracle.Footprint f = oracle.footprint(v);
            if (f.bands().isEmpty()) continue;
            for (var b : f.pieces())
                if (b.maxX() >= x0 && b.minX() <= x0 + 15 && b.maxZ() >= z0 && b.minZ() <= z0 + 15) {
                    out.add(f.bands());
                    break;
                }
        }
        return out;
    }

    private static boolean hasFieldOver(EdgePlan p, int cx, int cz) {
        for (Field f : p.fields) if (f.nearChunk(cx, cz)) return true;
        return false;
    }

    /**
     * The wheat fields (after the spacing check against every field within reach) whose blob can touch the chunk. The
     * wider plan list is only fetched when a candidate field is there, so most chunks never pay for it.
     */
    private List<Field> fieldsOver(int cx, int cz, List<EdgePlan> near) {
        List<Field> cand = new ArrayList<>();
        for (EdgePlan p : near) for (Field f : p.fields) if (f.nearChunk(cx, cz)) cand.add(f);
        if (cand.isEmpty()) return List.of();
        List<Field> all = new ArrayList<>();
        for (EdgePlan p : plansNear(cx, cz, 180)) all.addAll(p.fields);
        return ChunkMask.survivors(cand, all);
    }

    private static boolean hasDecorOrCamp(EdgePlan p, int cx, int cz) {
        long key = ChunkPos.pack(cx, cz);
        for (EdgePlan.Decor d : p.decor) if (d.chunk() == key) return true;
        return false;
    }

    public List<EdgePlan> readyPlans() {
        List<EdgePlan> out = new ArrayList<>();
        for (var en : plans.entrySet()) {
            var f = isPrimary(en.getKey()) ? en.getValue() : gated.get(en.getKey());
            if (f != null && f.isDone() && f.join() != null) out.add(f.join());
        }
        return out;
    }
}
