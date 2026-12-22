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
    private static final java.util.concurrent.atomic.LongAdder singleSum = new java.util.concurrent.atomic.LongAdder(), singleCount = new java.util.concurrent.atomic.LongAdder();

    /** Columns sampled one by one cost over 2 ms on average (vanilla terrain: 0.4 to 0.9): planning is slow in this world. */
    public static boolean slowTerrain() {
        long n = singleCount.sum();
        return n >= 100 && singleSum.sum() / n > 2_000_000L;
    }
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
        singleSum.reset();
        singleCount.reset();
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
        for (TerrainSampler t : all) {
            if (t.store != null) t.store.flush();
            //? if <1.21.2 || >=26.4 {
            /*t.engines.clear();
            t.surfaceTiles.clear();
            *///?}
        }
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
                        PREFETCHED.increment();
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
        if (sparse) SPARSE_MISSES.increment();
        boolean wanted = !sparse && chunkWanted(x >> 4, z >> 4);
        if (wanted && !batchFailed && DELAY_NANOS == 0 && compat() == null && BatchColumns.supports(generator)) {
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

    /** A chunk's batch costs several single columns: the first misses of a chunk stay single, a chunk that keeps being asked for gets batched. */
    private boolean chunkWanted(int chunkX, int chunkZ) {
        if (misses.size() > MAX_CACHE / 16) misses.clear();
        int n = misses.computeIfAbsent(((long) chunkX << 32) ^ (chunkZ & 0xffffffffL), k -> new AtomicInteger()).incrementAndGet();
        DENSE_MISSES.increment();
        MISS_HIST.incrementAndGet(Math.min(n, MISS_HIST.length() - 1));
        if (n > 1) MISS_HIST.decrementAndGet(Math.min(n - 1, MISS_HIST.length() - 1));
        return n > (engineOn() ? ENGINE_SINGLES : BatchColumns.SINGLES);
    }

    /** Dev counters: dense and sparse column misses, and how many chunks ended at each number of dense misses (last bucket = that many or more). */
    public static final java.util.concurrent.atomic.LongAdder DENSE_MISSES = new java.util.concurrent.atomic.LongAdder(),
        SPARSE_MISSES = new java.util.concurrent.atomic.LongAdder(), BATCH_FILLS = new java.util.concurrent.atomic.LongAdder();
    public static final java.util.concurrent.atomic.LongAdder PREFETCHED = new java.util.concurrent.atomic.LongAdder();
    public static final java.util.concurrent.atomic.AtomicLongArray MISS_HIST = new java.util.concurrent.atomic.AtomicLongArray(40);

    /** Dev: one chunk batched against single columns of the same chunk; {fill ns, single columns ns, mismatches}. */
    public long[] benchChunk(int chunkX, int chunkZ, int singles) {
        int minX = chunkX << 4, minZ = chunkZ << 4;
        int[] ground = new int[256], water = new int[256];
        long t0 = System.nanoTime();
        boolean ok = engineChunk(minX, minZ, ground, water) || BatchColumns.fill(generator, level, randomState, minX, minZ, ground, water);
        long fill = System.nanoTime() - t0;
        if (!ok) return new long[] {-1, 0, 0};
        long t1 = System.nanoTime();
        long bad = 0;
        for (int k = 0; k < singles; k++) {
            int i = (k * 37 + 5) & 255;
            Sample c = computeColumn(minX + (i & 15), minZ + (i >> 4));
            if (c.ground() != ground[i] || c.water() != water[i]) bad++;
        }
        return new long[] {fill, System.nanoTime() - t1, bad};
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
            boolean engine = engineChunk(minX, minZ, ground, water);
            if (!engine && !BatchColumns.fill(generator, level, randomState, minX, minZ, ground, water)) {
                batchFailed = true;
                return;
            }
            BATCH_FILLS.increment();
            long took = System.nanoTime() - t0, single = singleCost();
            // a chunk costs a few single columns, unless a terrain mod does work per NoiseChunk or wide volume (tiles,
            // erosion): then stop batching. A slow one is compared with columns of the same chunk taken right after it, so
            // a cold or busy machine does not look like such a mod; and three in a row
            int limit = engine ? 100 : 40;
            if ((!engine || BatchColumns.VOLUMES) && single != Long.MAX_VALUE && took > SLOW_FILL_NANOS && took > limit * single) {
                long t1 = System.nanoTime();
                for (int k = 0; k < 4; k++) computeNow(minX + k * 4 + 1, minZ + 14 - k * 4);
                single = Math.max(single, (System.nanoTime() - t1) / 4);
                if (took <= limit * single) slowFills.set(0);
                else if (slowFills.incrementAndGet() >= 3 && !batchFailed) {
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
        if (engineOn() || !batchFailed && BatchColumns.supports(generator)) {
            int[] gw = new int[2];
            try {
                long t0 = System.nanoTime();
                if (engineColumn(x, z, gw) || !batchFailed && BatchColumns.column(generator, level, randomState, x, z, gw)) {
                    long dt = System.nanoTime() - t0;
                    singleNanos = Math.min(singleNanos, dt);
                    singleSum.add(dt);
                    singleCount.increment();
                    biome(COLD, 64, COLD);
                    Holder<Biome> b = biome(x, Math.max(gw[0], gw[1]), z);
                    return new Sample(gw[0], gw[1], b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_DEEP_OCEAN), b.is(BiomeTags.IS_RIVER));
                }
            } catch (RuntimeException e) {
                batchFailed = true;
            }
        }
        //? if >=26.3 {
        long t0 = System.nanoTime();
        Sample s = computeColumn(x, z);
        singleSum.add(System.nanoTime() - t0);
        singleCount.increment();
        return s;
        //?} else {
        /*return computeColumn(x, z);
        *///?}
    }

    /** Dev: false = columns the way getBaseColumn builds them (-Dcountryroads.engine=false). */
    public static volatile boolean ENGINE = !"false".equals(System.getProperty("countryroads.engine"));

    //? if <1.21.2 || >=26.4 {
    /*private final java.util.concurrent.ConcurrentLinkedDeque<ColumnEngine> engines = new java.util.concurrent.ConcurrentLinkedDeque<>();
    private final AtomicInteger engineUses = new AtomicInteger();
    // an answer differed from Minecraft's own (a terrain mod the engine does not fit): Minecraft's code from then on
    private volatile boolean engineOff;
    private final ConcurrentHashMap<Long, float[]> surfaceTiles = new ConcurrentHashMap<>();

    private ColumnEngine borrow() {
        if (engineOff || !ENGINE) return null;
        ColumnEngine e = engines.pollFirst();
        //? if >=26.4 {
        /^if (e == null) e = BatchColumns.engine(generator, level, randomState, surfaceTiles);
        ^///?} else {
        if (e == null) e = BatchColumns.engine(generator, level, randomState);
        //?}
        if (e == null) engineOff = true;
        return e;
    }

    // the first columns and one in 512 later are also computed Minecraft's way
    private boolean engineAgrees(int x, int z, int ground, int water) {
        int[] want = new int[2];
        if (!BatchColumns.column(generator, level, randomState, x, z, want)) {
            Sample s = computeColumn(x, z);
            want[0] = s.ground();
            want[1] = s.water();
        }
        if (want[0] == ground && want[1] == water) return true;
        engineOff = true;
        engines.clear();
        io.github.profetgit.countryroads.CountryRoads.LOG.info("Terrain heights are read the slow way in this world: {},{} is {}/{}, not {}/{}", x, z, want[0], want[1], ground, water);
        return false;
    }

    private void engineFailed(RuntimeException e) {
        engineOff = true;
        engines.clear();
        io.github.profetgit.countryroads.CountryRoads.LOG.info("Terrain heights are read the slow way in this world: {}", e.toString());
    }
    *///?}

    /** Single-column misses in a chunk before the engine fills it: a whole chunk costs it about 17 to 25 single columns. */
    private static final int ENGINE_SINGLES = Integer.getInteger("countryroads.batchAfter", 16);

    private boolean engineOn() {
        //? if <1.21.2 || >=26.4 {
        /*return ENGINE && !engineOff;
        *///?} else {
        return false;
        //?}
    }

    private boolean engineColumn(int x, int z, int[] out) {
        //? if <1.21.2 || >=26.4 {
        /*ColumnEngine e = null;
        try {
            e = borrow();
            if (e == null) return false;
            e.column(x, z, out);
        } catch (RuntimeException failed) {
            engineFailed(failed);
            return false;
        }
        engines.addFirst(e);
        int n = engineUses.incrementAndGet();
        return n > 12 && (n & 511) != 0 || engineAgrees(x, z, out[0], out[1]);
        *///?} else {
        return false;
        //?}
    }

    private boolean engineChunk(int minX, int minZ, int[] ground, int[] water) {
        //? if <1.21.2 || >=26.4 {
        /*ColumnEngine e = null;
        try {
            e = borrow();
            if (e == null) return false;
            e.chunk(minX, minZ, ground, water);
        } catch (RuntimeException failed) {
            engineFailed(failed);
            return false;
        }
        engines.addFirst(e);
        int n = engineUses.incrementAndGet();
        if (n > 12 && (n & 63) != 0) return true;
        int i = n * 37 + 5 & 255;
        return engineAgrees(minX + (i & 15), minZ + (i >> 4), ground[i], water[i]);
        *///?} else {
        return false;
        //?}
    }

    /** What a single column costs here, to tell a slow batch from a slow world. 26.3: the mean of the columns computed one by one (the fastest one is far below it under load). */
    private long singleCost() {
        //? if >=26.3 {
        long n = singleCount.sum();
        return n < 8 ? Long.MAX_VALUE : singleSum.sum() / n;
        //?} else {
        /*return singleNanos;
        *///?}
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
