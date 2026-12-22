package io.github.profetgit.countryroads.world;

//? if <1.21.2 {
/*import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
*///?}
//? if >=26.4 {
/*import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
*///?}

/**
 * Ground and water of single columns before 1.21.2, the same blocks getBaseColumn gives, without a NoiseChunk per column.
 * The density functions are wrapped once and kept: the wrappers memoise by position instead of by NoiseChunk state, a
 * cell corner is computed only when a block between the corners asks for it, and the scan stops at the ground. One
 * thread at a time (TerrainSampler keeps a pool).
 *
 * From 26.4 (which keeps its samplers itself) a column is sampled in slabs from the sky down to the ground, and the
 * surface levels under the aquifers are remembered over columns: vanilla samples 49 of them for each single column.
 */
final class ColumnEngine {
    //? if <1.21.2 {
    /*private static final int MAX_SURFACES = 1 << 15;

    private final RandomState randomState;
    private final Aquifer.FluidPicker fluid;
    private final boolean aquifers;
    private final int levelMin, minY, height, cellWidth, cellHeight, cellMinY, cellCountY;
    private final NoiseRouter router;
    private final DensityFunction density, surface;
    private final NoiseChunk surfaces;
    private final java.util.ArrayList<Interpolated> interpolated = new java.util.ArrayList<>();
    private final Long2IntOpenHashMap surfaceLevels = new Long2IntOpenHashMap();
    private final Long2IntOpenHashMap cellTops = new Long2IntOpenHashMap();
    private long openKey = Long.MAX_VALUE;
    private int openY;
    private final Point corner = new Point(), probe = new Point();
    private final Cursor cursor = new Cursor();
    // the flat caches of the NoiseChunk this stands in for reach over quarts rangeX..rangeX+rangeSize
    private int rangeX, rangeZ, rangeSize;
    // cell corners kept: a grid of side corners from (originX, originZ)
    private int originX, originZ, side;

    private ColumnEngine(RandomState randomState, NoiseGeneratorSettings settings, NoiseSettings noise, int levelMin, Aquifer.FluidPicker fluid,
                         DensityFunctions.BeardifierOrMarker beardifier) {
        this.randomState = randomState;
        this.fluid = fluid;
        this.aquifers = settings.isAquifersEnabled();
        this.levelMin = levelMin;
        this.minY = noise.minY();
        this.height = noise.height();
        this.cellWidth = noise.getCellWidth();
        this.cellHeight = noise.getCellHeight();
        this.cellMinY = Math.floorDiv(minY, cellHeight);
        this.cellCountY = Math.floorDiv(height, cellHeight);
        BatchColumns.DAG.set(new IdentityHashMap<>());
        try {
            this.router = original(randomState.router()).mapAll(new Wrapper());
        } finally {
            BatchColumns.DAG.remove();
        }
        this.density = router.finalDensity();
        this.surface = router.initialDensityWithoutJaggedness();
        this.surfaces = new Surfaces(this, randomState, noise, beardifier, settings, fluid);
    }

    // C2ME replaces the router with compiled functions that only take NoiseChunk's own caches, and keeps the original
    private static NoiseRouter original(NoiseRouter router) {
        try {
            return router.getClass().getMethod("c2me$getOriginalNoiseRouter").invoke(router) instanceof NoiseRouter r ? r : router;
        } catch (ReflectiveOperationException e) {
            return router;
        }
    }

    static ColumnEngine create(RandomState randomState, NoiseGeneratorSettings settings, NoiseSettings noise, int levelMin, Aquifer.FluidPicker fluid,
                               DensityFunctions.BeardifierOrMarker beardifier) {
        if (noise.height() <= 0 || noise.getCellWidth() <= 0 || 16 % noise.getCellWidth() != 0 || Math.floorDiv(noise.height(), noise.getCellHeight()) <= 0) return null;
        return new ColumnEngine(randomState, settings, noise, levelMin, fluid, beardifier);
    }

    // one column; out = {ground, water}
    void column(int x, int z, int[] out) {
        begin(Math.floorDiv(x, cellWidth) * cellWidth, Math.floorDiv(z, cellWidth) * cellWidth, 1);
        scan(x, z, aquifer(x >> 4, z >> 4), out);
    }

    // all 256 columns of a chunk
    void chunk(int minX, int minZ, int[] ground, int[] water) {
        begin(minX, minZ, 16 / cellWidth);
        Aquifer aquifer = aquifer(minX >> 4, minZ >> 4);
        int[] out = new int[2];
        for (int dz = 0; dz < 16; dz++)
            for (int dx = 0; dx < 16; dx++) {
                scan(minX + dx, minZ + dz, aquifer, out);
                ground[dz << 4 | dx] = out[0];
                water[dz << 4 | dx] = out[1];
            }
    }

    private void begin(int x, int z, int cells) {
        originX = x;
        originZ = z;
        side = cells + 1;
        rangeX = x >> 2;
        rangeZ = z >> 2;
        rangeSize = cells * cellWidth >> 2;
        for (Interpolated f : interpolated) f.forget();
    }

    private Aquifer aquifer(int chunkX, int chunkZ) {
        return aquifers ? Aquifer.create(surfaces, new ChunkPos(chunkX, chunkZ), router, randomState.aquiferRandom(), minY, height, fluid) : Aquifer.createDisabled(fluid);
    }

    private void scan(int x, int z, Aquifer aquifer, int[] out) {
        Cursor c = cursor;
        c.column(x, z);
        int ground = levelMin, water = BatchColumns.NONE, open = aquifers ? openAbove(x, z) : Integer.MAX_VALUE;
        for (int y = (cellMinY + cellCountY) * cellHeight - 1, bottom = cellMinY * cellHeight; y >= bottom; y--) {
            c.at(y);
            double d = density.compute(c);
            BlockState s = y > open ? d > 0 ? null : fluid.computeFluid(x, y, z).at(y) : aquifer.computeSubstance(c, d);
            if (s != null) {
                if (s.isAir()) continue;
                if (!s.getFluidState().isEmpty()) {
                    if (water == BatchColumns.NONE) water = y;
                    continue;
                }
            }
            ground = y;
            break;
        }
        out[0] = ground;
        out[1] = water == BatchColumns.NONE ? ground : water;
    }

    // Above this Y the aquifer gives the plain fluid of the world: every aquifer centre it can pick (16x12x16 grid, up to
    // 10 blocks into a cell sideways, the layers above and below) is over 20 blocks above the surface level at that centre
    private int openAbove(int x, int z) {
        int gx = Math.floorDiv(x - 5, 16), gz = Math.floorDiv(z - 5, 16);
        long key = (long) gx << 32 | gz & 0xffffffffL;
        if (key == openKey) return openY;
        int max = Integer.MIN_VALUE;
        for (int cx = gx; cx <= gx + 1; cx++)
            for (int cz = gz; cz <= gz + 1; cz++) {
                long cell = ChunkPos.asLong(cx, cz);
                int top = cellTops.getOrDefault(cell, Integer.MIN_VALUE);
                if (top == Integer.MIN_VALUE) {
                    for (int dx = 0; dx <= 8; dx += 4)
                        for (int dz = 0; dz <= 8; dz += 4) top = Math.max(top, surfaceLevel(cx * 16 + dx, cz * 16 + dz));
                    if (cellTops.size() > MAX_SURFACES) cellTops.clear();
                    cellTops.put(cell, top);
                }
                max = Math.max(max, top);
            }
        openKey = key;
        return openY = max > 1 << 20 ? Integer.MAX_VALUE : max + 44;
    }

    // NoiseChunk.preliminarySurfaceLevel, remembered over columns
    private int surfaceLevel(int blockX, int blockZ) {
        int x = blockX >> 2 << 2, z = blockZ >> 2 << 2;
        long key = ChunkPos.asLong(x, z);
        int known = surfaceLevels.getOrDefault(key, Integer.MIN_VALUE);
        if (known != Integer.MIN_VALUE) return known;
        int level = Integer.MAX_VALUE;
        Point p = probe;
        p.x = x;
        p.z = z;
        for (int y = minY + height; y >= minY; y -= cellHeight) {
            p.y = y;
            if (surface.compute(p) > 0.390625) {
                level = y;
                break;
            }
        }
        if (surfaceLevels.size() > MAX_SURFACES) surfaceLevels.clear();
        surfaceLevels.put(key, level);
        return level;
    }

    // only there because the aquifer asks a NoiseChunk for the surface level
    private static final class Surfaces extends NoiseChunk {
        private final ColumnEngine engine;

        Surfaces(ColumnEngine engine, RandomState randomState, NoiseSettings noise, DensityFunctions.BeardifierOrMarker beardifier, NoiseGeneratorSettings settings,
                 Aquifer.FluidPicker fluid) {
            super(1, randomState, 0, 0, noise, beardifier, settings, fluid, Blender.empty());
            this.engine = engine;
        }

        @Override
        protected DensityFunction wrap(DensityFunction f) {
            return f;
        }

        @Override
        public int preliminarySurfaceLevel(int x, int z) {
            return engine.surfaceLevel(x, z);
        }
    }

    private static class Point implements DensityFunction.FunctionContext {
        int x, y, z;

        @Override
        public int blockX() {
            return x;
        }

        @Override
        public int blockY() {
            return y;
        }

        @Override
        public int blockZ() {
            return z;
        }
    }

    // the block being scanned and its place between the cell corners
    private final class Cursor extends Point {
        int cellX, cellY, cellZ, inX, inY, inZ;
        double dx, dy, dz;
        long stamp;

        void column(int x, int z) {
            this.x = x;
            this.z = z;
            cellX = (x - originX) / cellWidth;
            cellZ = (z - originZ) / cellWidth;
            inX = (x - originX) % cellWidth;
            inZ = (z - originZ) % cellWidth;
            dx = (double) inX / cellWidth;
            dz = (double) inZ / cellWidth;
        }

        void at(int y) {
            this.y = y;
            int up = y - cellMinY * cellHeight;
            cellY = up / cellHeight;
            inY = up % cellHeight;
            dy = (double) inY / cellHeight;
            stamp++;
        }
    }

    private final class Wrapper implements DensityFunction.Visitor {
        private final IdentityHashMap<DensityFunction, DensityFunction> seen = new IdentityHashMap<>();
        private final Map<DensityFunction, DensityFunction> markers = new HashMap<>();

        @Override
        public DensityFunction apply(DensityFunction f) {
            if (f instanceof DensityFunctions.HolderHolder h) return h.function().value();
            if (!(f instanceof DensityFunctions.MarkerOrMarked m)) return f;
            DensityFunction w = seen.get(f);
            if (w != null) return w;
            // equal markers share one wrapper, as in NoiseChunk
            w = markers.get(f);
            if (w == null) {
                DensityFunction inner = m.wrapped();
                w = switch (((StringRepresentable) (Object) m.type()).getSerializedName()) {
                    case "interpolated" -> {
                        Interpolated i = new Interpolated(inner);
                        interpolated.add(i);
                        yield i;
                    }
                    case "flat_cache" -> new Flat(inner);
                    case "cache_2d" -> new Column(inner);
                    case "cache_once" -> new Once(inner);
                    default -> inner;
                };
                markers.put(f, w);
            }
            seen.put(f, w);
            return w;
        }
    }

    private abstract static class Wrapped implements DensityFunction {
        final DensityFunction inner;

        Wrapped(DensityFunction inner) {
            this.inner = inner;
        }

        @Override
        public void fillArray(double[] out, DensityFunction.ContextProvider contexts) {
            contexts.fillAllDirectly(out, this);
        }

        @Override
        public DensityFunction mapAll(DensityFunction.Visitor visitor) {
            return visitor.apply(this);
        }

        @Override
        public double minValue() {
            return inner.minValue();
        }

        @Override
        public double maxValue() {
            return inner.maxValue();
        }

        @Override
        public KeyDispatchDataCodec<? extends DensityFunction> codec() {
            throw new UnsupportedOperationException();
        }
    }

    private final class Interpolated extends Wrapped {
        // corner columns bottom up, NaN = not computed yet
        private double[][] corners = new double[0][];
        private boolean[] used = new boolean[0];
        private long stamp = -1;
        private double value;

        Interpolated(DensityFunction inner) {
            super(inner);
        }

        void forget() {
            stamp = -1;
            if (corners.length < side * side) {
                corners = Arrays.copyOf(corners, side * side);
                used = Arrays.copyOf(used, side * side);
            }
            for (int i = 0; i < used.length; i++)
                if (used[i]) {
                    Arrays.fill(corners[i], Double.NaN);
                    used[i] = false;
                }
        }

        private double corner(int cx, int cy, int cz) {
            int i = cx * side + cz;
            double[] c = corners[i];
            if (c == null) {
                c = corners[i] = new double[cellCountY + 1];
                Arrays.fill(c, Double.NaN);
            }
            double v = c[cy];
            if (v == v) return v;
            used[i] = true;
            Point p = corner;
            p.x = originX + cx * cellWidth;
            p.y = (cellMinY + cy) * cellHeight;
            p.z = originZ + cz * cellWidth;
            return c[cy] = inner.compute(p);
        }

        // Mth.lerp3 without the corners that weigh nothing: x first, then y, then z
        private double edge(Cursor c, int cy, int cz) {
            double a = corner(c.cellX, cy, cz);
            return c.inX == 0 ? a : a + c.dx * (corner(c.cellX + 1, cy, cz) - a);
        }

        private double side(Cursor c, int cz) {
            double a = edge(c, c.cellY, cz);
            return c.inY == 0 ? a : a + c.dy * (edge(c, c.cellY + 1, cz) - a);
        }

        @Override
        public double compute(DensityFunction.FunctionContext ctx) {
            Cursor c = cursor;
            if (ctx != c) return inner.compute(ctx);
            if (stamp == c.stamp) return value;
            double a = side(c, c.cellZ);
            value = c.inZ == 0 ? a : a + c.dz * (side(c, c.cellZ + 1) - a);
            stamp = c.stamp;
            return value;
        }
    }

    // a value per 4x4 blocks, taken at y 0
    private final class Flat extends Wrapped {
        private final long[] keys = new long[256];
        private final double[] values = new double[256];

        Flat(DensityFunction inner) {
            super(inner);
            Arrays.fill(keys, Long.MAX_VALUE);
        }

        @Override
        public double compute(DensityFunction.FunctionContext ctx) {
            int x = ctx.blockX(), z = ctx.blockZ(), qx = x >> 2, qz = z >> 2;
            int rx = qx - rangeX, rz = qz - rangeZ;
            if (((x | z) & 3) != 0 && !(rx >= 0 && rz >= 0 && rx <= rangeSize && rz <= rangeSize)) return inner.compute(ctx);
            long key = (long) qx << 32 | qz & 0xffffffffL;
            int i = (qx & 15) << 4 | qz & 15;
            if (keys[i] == key) return values[i];
            double v = inner.compute(new DensityFunction.SinglePointContext(qx << 2, 0, qz << 2));
            keys[i] = key;
            return values[i] = v;
        }
    }

    private static final class Column extends Wrapped {
        private final long[] keys = new long[64];
        private final double[] values = new double[64];

        Column(DensityFunction inner) {
            super(inner);
            Arrays.fill(keys, Long.MAX_VALUE);
        }

        @Override
        public double compute(DensityFunction.FunctionContext ctx) {
            int x = ctx.blockX(), z = ctx.blockZ();
            long key = (long) x << 32 | z & 0xffffffffL;
            int i = (x >> 2 & 7) << 3 | z >> 2 & 7;
            if (keys[i] == key) return values[i];
            double v = inner.compute(ctx);
            keys[i] = key;
            return values[i] = v;
        }
    }

    private static final class Once extends Wrapped {
        private int x, y = Integer.MIN_VALUE, z;
        private double value;

        Once(DensityFunction inner) {
            super(inner);
        }

        @Override
        public double compute(DensityFunction.FunctionContext ctx) {
            int bx = ctx.blockX(), by = ctx.blockY(), bz = ctx.blockZ();
            if (bx == x && by == y && bz == z) return value;
            double v = inner.compute(ctx);
            x = bx;
            y = by;
            z = bz;
            return value = v;
        }
    }
    *///?}

    //? if >=26.4 {
    /*private static final int MAX_TILES = 1 << 14;
    // slabs: the sky down to ABOVE over the surface level, then steps of STEP blocks
    private static final int ABOVE = Integer.getInteger("countryroads.slabAbove", 8), STEP = Integer.getInteger("countryroads.slabStep", 24);

    private final RandomState randomState;
    private final DensityFunction density;
    private final Aquifer.Config aquifers;
    private final Aquifer.FluidPicker fluid;
    private final int levelMin, minY, height;
    // surface levels of 16x16 blocks, one per 4x4, shared by the engines of a world
    private final ConcurrentHashMap<Long, float[]> tiles;

    private ColumnEngine(RandomState randomState, NoiseGeneratorSettings settings, NoiseSettings noise, int levelMin, Aquifer.FluidPicker fluid, ConcurrentHashMap<Long, float[]> tiles) {
        this.randomState = randomState;
        this.density = settings.noiseRouter().finalDensity();
        this.aquifers = settings.aquifers().orElse(null);
        this.fluid = fluid;
        this.levelMin = levelMin;
        this.minY = noise.minY();
        this.height = noise.height();
        this.tiles = tiles;
    }

    static ColumnEngine create(RandomState randomState, NoiseGeneratorSettings settings, NoiseSettings noise, int levelMin, Aquifer.FluidPicker fluid, ConcurrentHashMap<Long, float[]> tiles) {
        return noise.height() <= 0 ? null : new ColumnEngine(randomState, settings, noise, levelMin, fluid, tiles);
    }

    void column(int x, int z, int[] out) {
        int[] ground = new int[1], water = new int[1];
        scan(x, z, 1, ground, water);
        out[0] = ground[0];
        out[1] = water[0];
    }

    void chunk(int minX, int minZ, int[] ground, int[] water) {
        scan(minX, minZ, 16, ground, water);
    }

    private void scan(int minX, int minZ, int size, int[] ground, int[] water) {
        java.util.Arrays.fill(ground, levelMin);
        java.util.Arrays.fill(water, BatchColumns.NONE);
        boolean[] done = new boolean[size * size];
        int left = done.length;
        var pool = randomState.acquireDensityBufferPool();
        SamplerContext context = SamplerContext.builder().useBufferArena(pool).enableCaches().build();
        try {
            DensitySamplerSet samplers = randomState.samplersWithContext(context);
            Aquifer aquifer = aquifers == null ? Aquifer.createDisabled(fluid) : aquifers.create(remembering(samplers, context),
                randomState.getOrCreateRandomFactory(net.minecraft.resources.Identifier.withDefaultNamespace("aquifer")),
                new DensityVolume(size, height, size, minX, minY, minZ), fluid);
            DensitySampler.Bound bound = samplers.get(density);
            int top = minY + height, bottom = top;
            if (aquifers != null) {
                int surface = Integer.MIN_VALUE;
                for (int dx = 0; dx < size; dx += 4)
                    for (int dz = 0; dz < size; dz += 4) surface = Math.max(surface, (int) level(samplers, minX + dx >> 2, minZ + dz >> 2));
                bottom = Math.floorDiv(surface + ABOVE, 8) * 8;
            }
            if (bottom >= top || bottom <= minY) bottom = Math.max(minY, top - 128);
            while (true) {
                DensityVolume slab = new DensityVolume(size, top - bottom, size, minX, bottom, minZ);
                try (ScopedDensityBuffer values = bound.sampleVolume(slab)) {
                    for (int z = 0; z < size; z++)
                        for (int x = 0; x < size; x++) {
                            int i = z * size + x;
                            if (done[i]) continue;
                            int at = slab.indexUnchecked(x, 0, z);
                            for (int y = top - bottom - 1; y >= 0; y--) {
                                BlockState s = aquifer.computeSubstance(minX + x, bottom + y, minZ + z, values.get(at + y));
                                if (s != null) {
                                    if (s.isAir()) continue;
                                    if (!s.getFluidState().isEmpty()) {
                                        if (water[i] == BatchColumns.NONE) water[i] = bottom + y;
                                        continue;
                                    }
                                }
                                ground[i] = bottom + y;
                                done[i] = true;
                                left--;
                                break;
                            }
                        }
                }
                if (left == 0 || bottom <= minY) break;
                top = bottom;
                bottom = Math.max(minY, top - STEP);
            }
        } finally {
            context.clearCaches();
            randomState.releaseDensityBufferPool(pool);
        }
        for (int i = 0; i < water.length; i++) if (water[i] == BatchColumns.NONE) water[i] = ground[i];
    }

    private float level(DensitySamplerSet samplers, int quartX, int quartZ) {
        long key = (long) (quartX >> 2) << 32 | (quartZ >> 2) & 0xffffffffL;
        float[] t = tiles.get(key);
        if (t == null) {
            t = new float[16];
            DensityVolume v = new DensityVolume(4, 1, 4, quartX >> 2 << 4, 0, quartZ >> 2 << 4, 4, 1, 4);
            try (ScopedDensityBuffer b = samplers.get(aquifers.surfaceLevel()).sampleVolume(v)) {
                for (int x = 0; x < 4; x++) for (int z = 0; z < 4; z++) t[x << 2 | z] = b.get(v.indexUnchecked(x, 0, z));
            }
            if (tiles.size() > MAX_TILES) tiles.clear();
            tiles.put(key, t);
        }
        return t[(quartX & 3) << 2 | quartZ & 3];
    }

    // the same samplers, but surface levels on the 4-block grid come from the tiles
    private DensitySamplerSet remembering(DensitySamplerSet samplers, SamplerContext context) {
        DensityFunction surface = aquifers.surfaceLevel();
        DensitySampler plain = randomState.getSampler(surface);
        DensitySampler kept = new DensitySampler() {
            @Override
            public void sampleVolume(SamplerContext c, DensityBuffer out, DensityVolume v) {
                for (int x = 0; x < v.sizeX(); x++)
                    for (int z = 0; z < v.sizeZ(); z++)
                        for (int y = 0; y < v.sizeY(); y++) out.set(v.indexUnchecked(x, y, z), sampleValue(c, v.blockX(x), v.blockY(y), v.blockZ(z)));
            }

            @Override
            public float sampleValue(SamplerContext c, int x, int y, int z) {
                return y == 0 && ((x | z) & 3) == 0 ? level(samplers, x >> 2, z >> 2) : plain.sampleValue(c, x, y, z);
            }
        };
        return f -> f == surface ? new DensitySampler.Bound(kept, context) : samplers.get(f);
    }
    *///?}
}
