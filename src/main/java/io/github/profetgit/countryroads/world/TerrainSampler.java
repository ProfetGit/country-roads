package io.github.profetgit.countryroads.world;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Ground and water height of a column before it generates, from the level's own generator (works with any noise
 * worldgen). Thread-safe; samples are memoised.
 */
public final class TerrainSampler {
    /** ground: Y of the top solid block; water: Y of the top fluid block above ground, or ground when dry. */
    public record Sample(int ground, int water, boolean ocean, boolean river) {
        public boolean wet() {
            return water > ground;
        }

        public int depth() {
            return water - ground;
        }
    }

    private static final int MAX_CACHE = 400_000;
    /** A far-away block: the biome tree keeps the last leaf and prefers it on a tie, so a lookup right after this one does not depend on the previous column. */
    private static final int COLD = 1 << 24;

    private final net.minecraft.world.level.LevelHeightAccessor level;
    private final ChunkGenerator generator;
    private final RandomState randomState;
    private final ThreadLocal<GenCompat.Biomes> biomes;
    private final ConcurrentHashMap<Long, Sample> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, AtomicInteger> misses = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, CompletableFuture<Void>> inFlight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, CompletableFuture<Sample>> pending = new ConcurrentHashMap<>();
    private volatile boolean batchFailed;
    private volatile io.github.profetgit.countryroads.compat.TerrainCompat compat;
    private volatile boolean compatChecked;
    private volatile long singleNanos = Long.MAX_VALUE;
    private final AtomicInteger slowFills = new AtomicInteger();

    private static final java.util.Map<ServerLevel, TerrainSampler> SHARED = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** One sampler per level shared by the planner and structure replays (FastHeights), so they share one column cache. */
    public static TerrainSampler shared(ServerLevel level) {
        return SHARED.computeIfAbsent(level, l -> {
            TerrainSampler t = new TerrainSampler(l);
            if (ColumnStore.ON) t.store = ColumnStore.open(l.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("data").resolve("countryroads").resolve("columns"), t.fingerprint());
            return t;
        });
    }

    /** The world's saved samples (shared samplers of a running server only). */
    private volatile ColumnStore store;

    /**
     * The server is stopping: every shared sampler refuses further samples, so the plans still queued or running for
     * this world end at their next column instead of holding the planner threads (and the old world in memory) while
     * the next world opens in the same game.
     */
    public static void closeAll() {
        synchronized (SHARED) {
            for (TerrainSampler t : SHARED.values()) t.closed = true;
        }
    }

    /** The server stopped: the next world gets its own samplers. */
    public static void forgetAll() {
        SHARED.clear();
    }

    private volatile boolean closed;

    /** This world closed (see {@link #closeAll}). */
    public boolean closed() {
        return closed;
    }

    /** Saves every shared sampler's new columns (server stop and every few minutes). */
    public static void flushAll() {
        java.util.List<TerrainSampler> all;
        synchronized (SHARED) {
            all = new java.util.ArrayList<>(SHARED.values());
        }
        for (TerrainSampler t : all) if (t.store != null) t.store.flush();
    }

    public ColumnStore store() {
        return store;
    }

    void useStore(ColumnStore store) {
        this.store = store;
    }

    /** Fresh samples of fixed probe columns: they change when the terrain does (another mod list, generator or seed). */
    long fingerprint() {
        long h = 0x51ED2700L ^ minY() * 31L ^ maxY();
        for (int i = 0; i < 6; i++) {
            Sample s = compute(-20000 + i * 7919, 15000 - i * 6007);
            h = (h ^ ColumnStore.pack(s)) * 0x100000001B3L;
        }
        return h;
    }

    /** False when columns come from a heightmap that only approximates the noise column, so they must not stand in for it. */
    public boolean exact() {
        var t = compat();
        return t == null || t.matchesNoiseColumn();
    }

    public TerrainSampler(ServerLevel level) {
        this(level.getChunkSource().getGenerator(), level.getChunkSource().randomState(), level);
    }

    /** Without a level (tests): the generator, its random state and the world's height range. */
    public TerrainSampler(ChunkGenerator generator, RandomState randomState, net.minecraft.world.level.LevelHeightAccessor height) {
        this.level = height;
        this.generator = generator;
        this.randomState = randomState;
        this.biomes = ThreadLocal.withInitial(() -> GenCompat.biomes(generator, randomState));
    }

    public int minY() {
        return level.getMinY();
    }

    public int maxY() {
        return level.getMaxY();
    }

    public int seaLevel() {
        return generator.getSeaLevel();
    }

    public Sample sample(int x, int z) {
        return sample(x, z, false);
    }

    /** For lattice lookups one column per chunk (router, coarse planner): never batched, and not counted toward a chunk's batch. */
    public Sample sampleSparse(int x, int z) {
        return sample(x, z, true);
    }

    /** Background helpers that sample a route's search area ahead of the search. A planner never waits on a queued helper task, only on a column a helper is already computing. */
    private static final java.util.concurrent.ExecutorService HELPERS = io.github.profetgit.countryroads.plan.Workers.pool(
        io.github.profetgit.countryroads.plan.Workers.samplers(), io.github.profetgit.countryroads.plan.Workers.factory("CountryRoads-sampler"));
    private static final int PREFETCH_TASK = 16;

    /** Samples these sparse columns on the helpers, in order, until cancelled; results land in the cache. */
    public void prefetchSparse(int[] xs, int[] zs, java.util.function.BooleanSupplier cancelled) {
        for (int from = 0; from < xs.length; from += PREFETCH_TASK) {
            int a = from, b = Math.min(xs.length, from + PREFETCH_TASK);
            HELPERS.execute(() -> {
                for (int k = a; k < b && !closed && !cancelled.getAsBoolean(); k++) {
                    long key = ((long) xs[k] << 32) ^ (zs[k] & 0xffffffffL);
                    if (cache.containsKey(key) || pending.containsKey(key)) continue;
                    try {
                        sampleSparse(xs[k], zs[k]);
                    } catch (RuntimeException e) {
                        return;
                    }
                }
            });
        }
    }

    private Sample sample(int x, int z, boolean sparse) {
        if (closed) throw new java.util.concurrent.CancellationException("world closed");
        long key = ((long) x << 32) ^ (z & 0xffffffffL);
        Sample s = cache.get(key);
        if (s != null) return s;
        ColumnStore st = store;
        if (st != null && (s = st.get(x, z)) != null) {
            if (cache.size() > MAX_CACHE) cache.clear();
            cache.put(key, s);
            return s;
        }
        if (!sparse && !batchFailed && DELAY_NANOS == 0 && compat() == null && BatchColumns.supports(generator) && chunkWanted(x >> 4, z >> 4)) {
            fillChunk(x >> 4, z >> 4);
            s = cache.get(key);
            if (s != null) return s;
        }
        CompletableFuture<Sample> mine = new CompletableFuture<>();
        CompletableFuture<Sample> other = pending.putIfAbsent(key, mine);
        if (other != null) return other.join();
        try {
            s = cache.get(key);
            if (s == null) {
                s = compute(x, z);
                if (cache.size() > MAX_CACHE) cache.clear();
                cache.put(key, s);
                if (st != null) st.put(x, z, s);
            }
            mine.complete(s);
            return s;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            pending.remove(key);
        }
    }

    public Holder<Biome> biome(int x, int y, int z) {
        return biomes.get().at(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z));
    }

    /** A terrain mod's own heightmap when this world uses one (one lookup per column instead of a whole noise column). */
    private io.github.profetgit.countryroads.compat.TerrainCompat compat() {
        var t = compat;
        if (t == null && !compatChecked) {
            t = io.github.profetgit.countryroads.compat.TerrainCompat.of(randomState);
            compat = t;
            compatChecked = true;
        }
        return t;
    }

    /** The slow noise-column sample, also used to check the fast one. */
    public Sample sampleColumn(int x, int z) {
        if (closed) throw new java.util.concurrent.CancellationException("world closed");
        return computeColumn(x, z);
    }

    /** One chunk's batch costs about three single columns: the first misses of a chunk stay single, a chunk that keeps being asked for gets batched. */
    private boolean chunkWanted(int chunkX, int chunkZ) {
        if (misses.size() > MAX_CACHE / 16) misses.clear();
        return misses.computeIfAbsent(((long) chunkX << 32) ^ (chunkZ & 0xffffffffL), k -> new AtomicInteger()).incrementAndGet() > BatchColumns.SINGLES;
    }

    private static final long SLOW_FILL_NANOS = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(20);

    /** All 256 columns of a chunk from one NoiseChunk; a thread that finds the chunk in flight waits for the computing one. */
    private void fillChunk(int chunkX, int chunkZ) {
        long ckey = ((long) chunkX << 32) ^ (chunkZ & 0xffffffffL);
        CompletableFuture<Void> mine = new CompletableFuture<>();
        CompletableFuture<Void> other = inFlight.putIfAbsent(ckey, mine);
        if (other != null) {
            other.join();
            return;
        }
        try {
            int minX = chunkX << 4, minZ = chunkZ << 4;
            int[] ground = new int[256], water = new int[256];
            long t0 = System.nanoTime();
            if (!BatchColumns.fill(generator, level, randomState, minX, minZ, ground, water)) {
                batchFailed = true;
                return;
            }
            long took = System.nanoTime() - t0, single = singleNanos;
            // a chunk costs a few single columns, unless a terrain mod does work per NoiseChunk (tiles, erosion): then
            // stop batching. Three in a row, so a garbage collection or a busy machine does not switch it off
            if (single != Long.MAX_VALUE && took > SLOW_FILL_NANOS && took > 40 * single) {
                if (slowFills.incrementAndGet() >= 3 && !batchFailed) {
                    batchFailed = true;
                    io.github.profetgit.countryroads.CountryRoads.LOG.info("Sampling terrain one column at a time: a whole chunk takes {} ms in this world, a column {} us",
                        took / 1_000_000, single / 1000);
                }
            } else slowFills.set(0);
            columns.add(256);
            columnNanos.add(took);
            if (cache.size() > MAX_CACHE) cache.clear();
            var quartBiomes = new java.util.HashMap<Long, Holder<Biome>>();
            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    int x = minX + dx, z = minZ + dz;
                    int i = dz << 4 | dx;
                    int y = Math.max(ground[i], water[i]);
                    long quart = ((long) QuartPos.fromBlock(y) << 8) | ((dz >> 2) << 2 | (dx >> 2));
                    Holder<Biome> b = quartBiomes.get(quart);
                    if (b == null) {
                        biome(COLD, 64, COLD);
                        b = biome(x, y, z);
                        quartBiomes.put(quart, b);
                    }
                    Sample s = new Sample(ground[i], water[i], b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_DEEP_OCEAN), b.is(BiomeTags.IS_RIVER));
                    cache.put(((long) x << 32) ^ (z & 0xffffffffL), s);
                    if (store != null) store.put(x, z, s);
                }
            }
        } catch (RuntimeException e) {
            batchFailed = true;
        } finally {
            inFlight.remove(ckey);
            mine.complete(null);
        }
    }

    /** Dev: every column costs this much extra, as under a slow custom terrain generator. */
    private static final long DELAY_NANOS = Long.getLong("countryroads.sampleDelayUs", 0) * 1000;

    /** Columns computed (not read from a cache) and the time they took, batches included. */
    public static final java.util.concurrent.atomic.LongAdder columns = new java.util.concurrent.atomic.LongAdder(),
        columnNanos = new java.util.concurrent.atomic.LongAdder();

    private Sample compute(int x, int z) {
        long began = System.nanoTime();
        try {
            return computeNow(x, z);
        } finally {
            columns.increment();
            columnNanos.add(System.nanoTime() - began);
        }
    }

    private Sample computeNow(int x, int z) {
        if (DELAY_NANOS > 0) {
            java.util.concurrent.locks.LockSupport.parkNanos(DELAY_NANOS);
            return computeColumn(x, z);
        }
        var u = compat();
        if (u != null) {
            var c = u.at(x, z);
            biome(COLD, 64, COLD);
            Holder<Biome> b = biome(x, Math.max(c.ground(), c.water()), z);
            return new Sample(c.ground(), c.water(), b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_DEEP_OCEAN), b.is(BiomeTags.IS_RIVER));
        }
        if (!batchFailed && BatchColumns.supports(generator)) {
            int[] gw = new int[2];
            try {
                long t0 = System.nanoTime();
                if (BatchColumns.column(generator, level, randomState, x, z, gw)) {
                    singleNanos = Math.min(singleNanos, System.nanoTime() - t0);
                    biome(COLD, 64, COLD);
                    Holder<Biome> b = biome(x, Math.max(gw[0], gw[1]), z);
                    return new Sample(gw[0], gw[1], b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_DEEP_OCEAN), b.is(BiomeTags.IS_RIVER));
                }
            } catch (RuntimeException e) {
                batchFailed = true;
            }
        }
        return computeColumn(x, z);
    }

    private Sample computeColumn(int x, int z) {
        NoiseColumn col = generator.getBaseColumn(x, z, level, randomState);
        int min = level.getMinY();
        int water = Integer.MIN_VALUE;
        int ground = min;
        for (int y = level.getMaxY(); y >= min; y--) {
            BlockState s = col.getBlock(y);
            if (s == null) {
                ground = y;
                break;
            }
            if (s.isAir()) continue;
            if (!s.getFluidState().isEmpty()) {
                if (water == Integer.MIN_VALUE) water = y;
                continue;
            }
            ground = y;
            break;
        }
        if (water == Integer.MIN_VALUE) water = ground;
        biome(COLD, 64, COLD);
        Holder<Biome> b = biome(x, Math.max(ground, water), z);
        return new Sample(ground, water, b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_DEEP_OCEAN), b.is(BiomeTags.IS_RIVER));
    }
}
