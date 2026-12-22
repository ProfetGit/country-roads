package io.github.profetgit.countryroads.plan;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * Holds a chunk back in the generation pipeline until its roads are planned, without holding a thread. The road and
 * camp hooks used to wait inside the generation step (CompletableFuture.join), and vanilla runs those steps one at a
 * time per world: one chunk waiting on a road plan stopped every other chunk, saved ones loading for a respawn too,
 * and a server thread waiting on any of them froze the game. Now a new chunk's CARVERS step (1.21+; the FEATURES step
 * of the chunk and its 8 neighbours needs them at CARVERS) or its FEATURES scheduling (1.20.1) completes only once
 * the masks the road hook reads are ready, and a brand-new chunk's load (1.21+) or STRUCTURE_STARTS scheduling
 * (1.20.1) once the camp hook's plans are (chunk systems that never run vanilla's chunk load, as C2ME's: the
 * STRUCTURE_STARTS step itself, {@link #campStep}): the hooks then find everything done and never block. Same plans and the
 * same painting, so the same roads. -Dcountryroads.blockingWait=true = the old waiting inside the step.
 *
 * <p>The wait cap: when the server thread itself waits for a chunk (a respawn, a portal or a teleport into new ground)
 * longer than {@link #CAP_MS}, the gates around that chunk open. Those chunks generate without waiting for their roads
 * (a first plan in new ground under heavy terrain mods took 30-100 s, all of it a frozen server) and stay unmarked;
 * {@link io.github.profetgit.countryroads.retro.Retrofit} paints their roads in from the same plans once the plans are
 * done, as for chunks generated before the mod was installed. Wayside camps whose lookup is not ready by then are left
 * out. The deferred chunks are saved with the world (data/countryroads/deferred.txt), so a restart still paints them.
 * -Dcountryroads.waitCapMs=0 turns the cap off.
 */
public final class RoadGate {
    public static final boolean ON = !Boolean.getBoolean("countryroads.blockingWait");
    public static final AtomicLong gatedFeatures = new AtomicLong(), gatedCamps = new AtomicLong();

    /** How long the server thread may wait on a chunk's road plans before the chunks around it generate without them. */
    public static final long CAP_MS = Long.getLong("countryroads.waitCapMs", 2000);
    /** Chunks a waited-for chunk needs at CARVERS (its FEATURES step needs its neighbours there, and LIGHT theirs), plus one. */
    static final int MASK_REACH = 3;
    /** Chunks a waited-for chunk needs at STRUCTURE_STARTS: STRUCTURE_REFERENCES reads starts 8 out, from the MASK_REACH ring. */
    static final int CAMP_REACH = 8 + MASK_REACH;
    /** A wait older than this is a leftover (its end was never seen), not a server thread still waiting. */
    private static final long STALE_NANOS = TimeUnit.MINUTES.toNanos(10);
    public static final AtomicLong releases = new AtomicLong(), deferredRoads = new AtomicLong(), skippedCamps = new AtomicLong();
    /** Dev: no new chunk waits for its roads, as if the cap had run out everywhere (tests Retrofit's late painting). */
    public static final boolean DEFER_ALL = Boolean.getBoolean("countryroads.deferAll");

    /**
     * The longest any new chunk is held for its road plans, whoever is waiting (world creation and pregeneration wait
     * without blocking the server thread, so the cap above never sees them: a slow terrain mod left them stuck). After
     * one gate ran out, or the terrain is measured to be slow, later ones in this world wait only
     * {@link #SLOW_PATIENCE_MS}. 0 = no limit.
     */
    private static final long PATIENCE_MS = Long.getLong("countryroads.planPatienceMs", 20_000);
    private static final long SLOW_PATIENCE_MS = 2000;
    private static volatile boolean slow;

    /** Set while the server stops: every gate opens, and chunks still generating skip their roads (GenContext.skipRoads). */
    public static volatile boolean stopping;
    private static final Set<CompletableFuture<Void>> OPEN = ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<Long, Set<CompletableFuture<Void>>> MASK_GATES = new ConcurrentHashMap<>(), CAMP_GATES = new ConcurrentHashMap<>();
    /** Overworld chunks that generated without waiting for their roads: Retrofit paints them (saved with the world). */
    private static final Set<Long> DEFERRED = ConcurrentHashMap.newKeySet();
    /** Deferred chunks that have been fully generated: safe to load again for their roads without generating anything. */
    private static final Set<Long> FINISHED = ConcurrentHashMap.newKeySet();
    /**
     * Chunks painted late, and when: the version on disk may still be the unpainted one until the chunk is saved again,
     * so they stay in the file for a while. After a crash they count as waiting; one that was saved is simply skipped.
     */
    private static final ConcurrentHashMap<Long, Long> PAINTED_LATE = new ConcurrentHashMap<>();
    /** A little over the game's own autosave interval (5 minutes). */
    private static final long UNSAVED_NANOS = TimeUnit.MINUTES.toNanos(6);
    /** Overworld chunks whose wayside-camp lookup may be skipped when it is not ready (generation only, not saved). */
    private static final Set<Long> CAMPS_OFF = ConcurrentHashMap.newKeySet();

    /** A chunk the server thread is waiting for: when it began, and how many nested waits for it are open. */
    private static final class Wait {
        final long since = System.nanoTime();
        final ServerLevel level;
        int depth;
        volatile boolean released, urgent;

        Wait(ServerLevel level, boolean urgent) {
            this.level = level;
            this.urgent = urgent;
        }
    }

    /** The server thread's chunk waits in progress (overworld chunk key); changed on the server thread only. */
    private static final ConcurrentHashMap<Long, Wait> WAITS = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ScheduledExecutorService CAP = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "CountryRoads-cap");
        t.setDaemon(true);
        return t;
    });
    private static volatile Path file;
    private static volatile boolean dirty;
    private static volatile long lastNotice;
    static final boolean TRACE = Boolean.getBoolean("countryroads.traceCap");

    private static void trace(String what, long key) {
        if (TRACE) io.github.profetgit.countryroads.CountryRoads.LOG.info("CR-CAP {} {},{} waits={} on {}", what, ChunkPos.getX(key), ChunkPos.getZ(key), WAITS.size(), Thread.currentThread().getName());
    }

    private RoadGate() {}

    public static void serverStarting(MinecraftServer server) {
        stopping = false;
        slow = false;
        WAITS.clear();
        DEFERRED.clear();
        FINISHED.clear();
        PAINTED_LATE.clear();
        CAMPS_OFF.clear();
        dirty = false;
        try {
            file = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data").resolve("countryroads").resolve("deferred.txt");
            if (Files.exists(file))
                for (String line : Files.readAllLines(file)) {
                    String[] p = line.trim().split(" ");
                    if (p.length < 2) continue;
                    long k = ChunkPos.pack(Integer.parseInt(p[0]), Integer.parseInt(p[1]));
                    DEFERRED.add(k);
                    if (p.length > 2) FINISHED.add(k);
                }
        } catch (Exception e) {
            io.github.profetgit.countryroads.CountryRoads.LOG.warn("Could not read the chunks waiting for their roads: {}", e.toString());
        }
    }

    public static void serverStopping() {
        stopping = true;
        for (CompletableFuture<Void> g : OPEN) g.complete(null);
        OPEN.clear();
        MASK_GATES.clear();
        CAMP_GATES.clear();
        // a clean stop saves every chunk
        if (!PAINTED_LATE.isEmpty()) {
            PAINTED_LATE.clear();
            dirty = true;
        }
        save();
    }

    /** Writes the deferred chunks when they changed (server stop and every few minutes). */
    public static synchronized void save() {
        Path f = file;
        if (f == null || !dirty) return;
        dirty = false;
        try {
            Files.createDirectories(f.getParent());
            StringBuilder sb = new StringBuilder();
            for (long k : DEFERRED) sb.append(ChunkPos.getX(k)).append(' ').append(ChunkPos.getZ(k)).append(FINISHED.contains(k) ? " full" : "").append('\n');
            long now = System.nanoTime();
            for (var it = PAINTED_LATE.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                if (now - e.getValue() > UNSAVED_NANOS) it.remove();
                else sb.append(ChunkPos.getX(e.getKey())).append(' ').append(ChunkPos.getZ(e.getKey())).append(" full\n");
            }
            Path tmp = f.resolveSibling("deferred.txt.tmp");
            Files.writeString(tmp, sb);
            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            dirty = true;
            io.github.profetgit.countryroads.CountryRoads.LOG.warn("Could not save the chunks waiting for their roads: {}", e.toString());
        }
    }

    private static CompletableFuture<Void> track(CompletableFuture<Void> inner) {
        CompletableFuture<Void> g = new CompletableFuture<>();
        OPEN.add(g);
        inner.whenComplete((v, err) -> {
            g.complete(null);
            OPEN.remove(g);
        });
        if (stopping) g.complete(null);
        return g;
    }

    private static void register(ConcurrentHashMap<Long, Set<CompletableFuture<Void>>> gates, long key, CompletableFuture<Void> g) {
        gates.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(g);
        g.whenComplete((v, err) -> gates.computeIfPresent(key, (k, s) -> {
            s.remove(g);
            return s.isEmpty() ? null : s;
        }));
    }

    /** Opens this chunk's gates of one kind (marking the chunk first, so its hook sees the mark); false when it had none. */
    private static boolean open(ConcurrentHashMap<Long, Set<CompletableFuture<Void>>> gates, long key, Set<Long> mark) {
        Set<CompletableFuture<Void>> s = gates.remove(key);
        if (s == null) return false;
        if (mark.add(key) && mark == DEFERRED) {
            deferredRoads.incrementAndGet();
            dirty = true;
        }
        for (CompletableFuture<Void> g : s) g.complete(null);
        return true;
    }

    /**
     * Opens the gate anyway once it has been held too long; its chunk is then handled as after the wait cap. Looked at
     * every half second, so a gate held before the terrain was measured slow gives up early once it is.
     */
    private static void limit(ConcurrentHashMap<Long, Set<CompletableFuture<Void>>> gates, long key, CompletableFuture<Void> g, Set<Long> mark) {
        if (PATIENCE_MS <= 0) return;
        patience(gates, key, g, mark, System.nanoTime());
    }

    private static void patience(ConcurrentHashMap<Long, Set<CompletableFuture<Void>>> gates, long key, CompletableFuture<Void> g, Set<Long> mark, long since) {
        CAP.schedule(() -> {
            if (g.isDone() || stopping) return;
            long allowed = slow || io.github.profetgit.countryroads.world.TerrainSampler.slowTerrain() ? Math.min(SLOW_PATIENCE_MS, PATIENCE_MS) : PATIENCE_MS;
            if (System.nanoTime() - since < TimeUnit.MILLISECONDS.toNanos(allowed)) {
                patience(gates, key, g, mark, since);
                return;
            }
            if (!slow) {
                slow = true;
                io.github.profetgit.countryroads.CountryRoads.LOG.warn("Road planning is very slow in this world (a terrain mod?): new chunks no longer wait long for it."
                    + " Roads are painted into them when their plans are done, and some wayside camps are left out.");
            }
            open(gates, key, mark);
        }, 500, TimeUnit.MILLISECONDS);
    }

    /**
     * Done when the road masks of these chunks are ready; null when there is nothing to wait for. rank: the chunk's
     * ticket level (vanilla's own order: lower is nearer a player or a forced chunk), so the plans of the chunks
     * players wait for go first, as when the generation queue reached them in that order.
     */
    public static CompletableFuture<Void> masks(ServerLevel level, ChunkPos center, int radius, long rank) {
        if (!ON) return null;
        if (DEFER_ALL && RoadNetwork.get(level) != null) {
            defer(center.pack());
            return null;
        }
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) return null;
        int side = 2 * radius + 1;
        long[] keys = new long[side * side];
        for (int i = 0; i < keys.length; i++) keys[i] = ChunkPos.pack(center.x() - radius + i % side, center.z() - radius + i / side);
        CompletableFuture<Void> f = n.masksReady(keys, rank);
        if (f.isDone() || stopping) return null;
        long key = center.pack();
        if (released(center.x(), center.z(), MASK_REACH)) {
            defer(key);
            return null;
        }
        gatedFeatures.incrementAndGet();
        CompletableFuture<Void> g = track(f);
        register(MASK_GATES, key, g);
        limit(MASK_GATES, key, g, DEFERRED);
        // the cap may have passed between the check and the registration
        if (released(center.x(), center.z(), MASK_REACH)) open(MASK_GATES, key, DEFERRED);
        return g;
    }

    public static final AtomicLong urgent = new AtomicLong();

    /** The server thread waits for this chunk: its plans (and those of the chunks around it) go first. */
    public static void urgent(ServerLevel level, int cx, int cz) {
        RoadNetwork n = RoadNetwork.get(level);
        if (n != null && n.urgent(cx, cz)) urgent.incrementAndGet();
    }

    /**
     * The server thread starts waiting for this chunk (ServerChunkCache.getChunk's blocking path). load=false waits
     * (collision checks, hundreds a second, nearly all over at once) only go first once they last URGENT_NANOS.
     */
    public static void waitBegin(ServerLevel level, int cx, int cz, boolean load) {
        if (load) urgent(level, cx, cz);
        if (!ON || CAP_MS <= 0 || stopping || RoadNetwork.get(level) == null) return;
        long key = ChunkPos.pack(cx, cz);
        Wait w = WAITS.get(key);
        if (w != null && System.nanoTime() - w.since < STALE_NANOS) {
            w.depth++;
            return;
        }
        WAITS.put(key, new Wait(level, load));
        trace("begin", key);
        if (!checking) {
            checking = true;
            // most waits end within a tick: one checker looks at the open ones every 100 ms rather than a timer each
            CAP.scheduleWithFixedDelay(RoadGate::checkWaits, 100, 100, TimeUnit.MILLISECONDS);
        }
    }

    private static volatile boolean checking;
    private static final long URGENT_NANOS = TimeUnit.MILLISECONDS.toNanos(100);

    private static void checkWaits() {
        if (WAITS.isEmpty()) return;
        long cap = TimeUnit.MILLISECONDS.toNanos(CAP_MS), now = System.nanoTime();
        for (var e : WAITS.entrySet()) {
            Wait w = e.getValue();
            if (!w.urgent && now - w.since >= URGENT_NANOS) {
                w.urgent = true;
                urgent(w.level, ChunkPos.getX(e.getKey()), ChunkPos.getZ(e.getKey()));
            }
            if (!w.released && now - w.since >= cap) {
                w.released = true;
                try {
                    release(e.getKey());
                } catch (Throwable t) {
                    io.github.profetgit.countryroads.CountryRoads.LOG.warn("Road wait cap failed: {}", t.toString());
                }
            }
        }
    }

    /** End of a server tick: no chunk wait spans it, so an entry left now lost its end (an exception in the wait). */
    public static void tickEnd() {
        if (!WAITS.isEmpty()) WAITS.clear();
    }

    /** The server thread's wait for this chunk is over. */
    public static void waitEnd(ServerLevel level, int cx, int cz) {
        if (WAITS.isEmpty()) return;
        long key = ChunkPos.pack(cx, cz);
        Wait w = WAITS.get(key);
        if (w == null) return;
        if (w.depth > 0) w.depth--;
        else {
            WAITS.remove(key);
            trace("end", key);
        }
    }

    /** Near a chunk the server thread has been waiting for longer than the cap. */
    private static boolean released(int cx, int cz, int reach) {
        if (WAITS.isEmpty() || CAP_MS <= 0) return false;
        long now = System.nanoTime(), cap = TimeUnit.MILLISECONDS.toNanos(CAP_MS);
        for (var e : WAITS.entrySet()) {
            long age = now - e.getValue().since;
            if (age < cap || age > STALE_NANOS) continue;
            if (Math.abs(ChunkPos.getX(e.getKey()) - cx) <= reach && Math.abs(ChunkPos.getZ(e.getKey()) - cz) <= reach) return true;
        }
        return false;
    }

    /** This chunk generates without its roads; Retrofit paints them (overworld chunk key). */
    public static void defer(long key) {
        if (DEFERRED.add(key)) {
            deferredRoads.incrementAndGet();
            dirty = true;
        }
    }

    /** The cap ran out while the server thread still waits for this chunk: the gates around it open. */
    private static void release(long key) {
        Wait w = WAITS.get(key);
        trace("release", key);
        if (w == null || stopping || System.nanoTime() - w.since > STALE_NANOS) return;
        int cx = ChunkPos.getX(key), cz = ChunkPos.getZ(key), roads = 0, camps = 0;
        for (int dx = -CAMP_REACH; dx <= CAMP_REACH; dx++)
            for (int dz = -CAMP_REACH; dz <= CAMP_REACH; dz++) {
                long k = ChunkPos.pack(cx + dx, cz + dz);
                if (Math.abs(dx) <= MASK_REACH && Math.abs(dz) <= MASK_REACH && open(MASK_GATES, k, DEFERRED)) roads++;
                if (open(CAMP_GATES, k, CAMPS_OFF)) camps++;
            }
        releases.incrementAndGet();
        long now = System.nanoTime();
        if (roads + camps > 0 && now - lastNotice > TimeUnit.SECONDS.toNanos(30)) {
            lastNotice = now;
            io.github.profetgit.countryroads.CountryRoads.LOG.info("The server waited over {} ms for chunk {},{} while its roads were still being planned: {} chunks around it"
                + " generate now and get their roads painted in when the plans are done", CAP_MS, cx, cz, roads + camps);
        }
        if (roads > 0) save();
    }

    /** This chunk generates without waiting for its roads; Retrofit paints them (overworld chunk key). */
    public static boolean deferred(ChunkPos pos) {
        return !DEFERRED.isEmpty() && DEFERRED.contains(pos.pack());
    }

    /** The chunks still waiting for their roads (overworld chunk keys; a copy). */
    public static long[] deferredChunks() {
        if (DEFERRED.isEmpty()) return new long[0];
        return DEFERRED.stream().mapToLong(Long::longValue).toArray();
    }

    /** The deferred chunk got its roads (generation found its plans ready after all, or Retrofit painted it). */
    public static void undefer(ChunkPos pos) {
        if (DEFERRED.remove(pos.pack())) {
            if (FINISHED.remove(pos.pack())) PAINTED_LATE.put(pos.pack(), System.nanoTime());
            dirty = true;
        }
    }

    /** A deferred chunk was seen fully generated. */
    public static void finished(ChunkPos pos) {
        if (DEFERRED.contains(pos.pack()) && FINISHED.add(pos.pack())) dirty = true;
    }

    public static boolean finished(long key) {
        return FINISHED.contains(key);
    }

    /** This chunk's wayside-camp lookup is skipped when its plans are not ready (the cap opened its gate). */
    public static boolean campOptional(ChunkPos pos) {
        return !CAMPS_OFF.isEmpty() && CAMPS_OFF.contains(pos.pack());
    }

    public static final AtomicLong campHeldNanos = new AtomicLong(), campWaitsCut = new AtomicLong(), campSteps = new AtomicLong();
    /** Longest a generation thread may wait in {@link #awaitOrRelease} (no gate held the chunk back): then the camp is left out. */
    private static final long AWAIT_MAX_NANOS = TimeUnit.MILLISECONDS.toNanos(Long.getLong("countryroads.campWaitMs", 500));
    private static volatile boolean heldNoticed;

    /**
     * Waits until ready says so (true), or gives up (false) while the server thread has been waiting on any chunk longer
     * than the cap, or after AWAIT_MAX_NANOS. Only reached when no gate held the chunk back (a chunk system that runs
     * neither vanilla's chunk load nor ChunkStep.apply): a wait here holds a generation thread, and with every thread
     * of the pool held (C2ME's, in beta.9) no chunk anywhere generates until the plans are done.
     */
    public static boolean awaitOrRelease(java.util.function.BooleanSupplier ready, ChunkPos pos) {
        long t0 = System.nanoTime();
        try {
            while (!ready.getAsBoolean()) {
                if (stopping || campOptional(pos) || released(pos.x(), pos.z(), Integer.MAX_VALUE / 2)) return false;
                if (System.nanoTime() - t0 > AWAIT_MAX_NANOS) {
                    campWaitsCut.incrementAndGet();
                    if (!heldNoticed) {
                        heldNoticed = true;
                        io.github.profetgit.countryroads.CountryRoads.LOG.info("Chunks generate on threads Country Roads cannot hold them back on ({}): a wayside camp is left"
                            + " out where its road is not planned within {} ms, so generation never waits on it", Thread.currentThread().getName(), AWAIT_MAX_NANOS / 1_000_000);
                    }
                    return false;
                }
                java.util.concurrent.locks.LockSupport.parkNanos(25_000_000L);
            }
            return true;
        } finally {
            campHeldNanos.addAndGet(System.nanoTime() - t0);
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger STARTS_THREADS = new java.util.concurrent.atomic.AtomicInteger();
    /** Runs the STRUCTURE_STARTS steps {@link #campStep} held back, once their plans are done (never a planner or gate thread). */
    public static final java.util.concurrent.Executor STARTS = Workers.pool(
        Math.max(2, Runtime.getRuntime().availableProcessors() / 4), Workers.factory(() -> "CountryRoads-starts-" + STARTS_THREADS.incrementAndGet()));

    /**
     * The camp gate in front of a new chunk's STRUCTURE_STARTS step itself (ChunkStep.apply), for chunk systems that never
     * run vanilla's chunk load the {@link #camp} gate sits on (C2ME, Moonrise): done when the step may run, null when it
     * may run now. Under vanilla the load gate waited already, so the plans are done and this is always null.
     */
    public static CompletableFuture<Void> campStep(ServerLevel level, ChunkPos pos, long rank) {
        if (!ON || stopping || campOptional(pos)) return null;
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) return null;
        if (!n.camps.available()) {
            n.askAhead(pos.x(), pos.z(), rank);
            return null;
        }
        if (n.regionKnown(pos.x(), pos.z()) && n.plansReady(pos.x(), pos.z(), 80)) return null;
        CompletableFuture<Void> g = camp(level, pos, rank);
        if (g != null) campSteps.incrementAndGet();
        return g;
    }

    public static void campDone(ChunkPos pos, boolean skipped) {
        CAMPS_OFF.remove(pos.pack());
        if (skipped) skippedCamps.incrementAndGet();
    }

    /** Done when the wayside-camp lookup of this chunk is ready; null when there is nothing to wait for. */
    public static CompletableFuture<Void> camp(ServerLevel level, ChunkPos pos, long rank) {
        if (!ON) return null;
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null || stopping) return null;
        if (!n.camps.available()) {
            // nothing to hold the chunk back for, but its roads get planned while it generates
            n.askAhead(pos.x(), pos.z(), rank);
            return null;
        }
        CompletableFuture<Void> f = n.campReady(pos.x(), pos.z(), rank);
        if (f.isDone() || stopping) return null;
        long key = pos.pack();
        if (released(pos.x(), pos.z(), CAMP_REACH)) {
            CAMPS_OFF.add(key);
            return null;
        }
        gatedCamps.incrementAndGet();
        CompletableFuture<Void> g = track(f);
        register(CAMP_GATES, key, g);
        limit(CAMP_GATES, key, g, CAMPS_OFF);
        if (released(pos.x(), pos.z(), CAMP_REACH)) open(CAMP_GATES, key, CAMPS_OFF);
        return g;
    }
}
