package io.github.profetgit.countryroads.world;

import io.github.profetgit.countryroads.mixin.NoiseBasedChunkGeneratorAccessor;
import java.util.Arrays;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
//? if >=26.3 {
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
//?} else {
/*import net.minecraft.world.level.levelgen.DensityFunctions;
*///?}

/**
 * Ground and water of every column of one chunk from a single NoiseChunk, the same blocks and the same scan as
 * {@code getBaseColumn} + top-down search, without building a NoiseChunk per column.
 */
public final class BatchColumns {
    private BatchColumns() {}

    static final int NONE = Integer.MIN_VALUE;
    /** 26.3+: density is sampled a volume at a time (a terrain mod may build tiles for a wide one). */
    //? if >=26.3 {
    static final boolean VOLUMES = true;
    //?} else {
    /*static final boolean VOLUMES = false;
    *///?}

    /** HolderHolderMixin can memoise HolderHolder.mapAll (26.2+ maps through mapChildren; the fast wrap needs the memo). */
    //? if <26.2 {
    /*static final boolean DAG_MIXIN = true;
    *///?} else {
    static final boolean DAG_MIXIN = false;
    //?}

    /** Off: ChunkNoise uses vanilla wrap (`-Dcountryroads.slowWrap=true`; samplebench toggles it). */
    public static volatile boolean FAST_WRAP = DAG_MIXIN && !Boolean.getBoolean("countryroads.slowWrap");

    /**
     * Single-column misses in a chunk before it is batched (-Dcountryroads.batchAfter=N). 26.3 samples a volume, so a
     * chunk costs many single columns there and a chunk is only batched once it has missed about as many.
     */
    //? if >=26.3 {
    static final int SINGLES = Integer.getInteger("countryroads.batchAfter", 10);
    //?} else {
    /*static final int SINGLES = Integer.getInteger("countryroads.batchAfter", 1);
    *///?}

    static boolean supports(ChunkGenerator generator) {
        return generator instanceof NoiseBasedChunkGenerator;
    }

    /** Index of a column inside the arrays: (z & 15) * 16 + (x & 15). */
    static int index(int x, int z) {
        return ((z & 15) << 4) | (x & 15);
    }

    /** Fills ground and water (256 each) for the chunk whose min block corner is (minX, minZ); false when it cannot batch. */
    static boolean fill(ChunkGenerator generator, net.minecraft.world.level.LevelHeightAccessor level, RandomState randomState, int minX, int minZ, int[] ground, int[] water) {
        if (!(generator instanceof NoiseBasedChunkGenerator noiseGen)) return false;
        NoiseGeneratorSettings settings = noiseGen.generatorSettings().value();
        Aquifer.FluidPicker fluid = ((NoiseBasedChunkGeneratorAccessor) (Object) noiseGen).countryroads$globalFluidPicker().get();
        NoiseSettings noiseSettings = settings.noiseSettings().clampToHeightAccessor(level);
        if (noiseSettings.height() <= 0) return false;
        int levelMin = level.getMinY();
        Arrays.fill(ground, levelMin);
        Arrays.fill(water, NONE);
        boolean[] done = new boolean[256];
        //? if <26.4 {
        BlockState defaultState = settings.defaultBlock();
        //?}
        //? if >=26.4 {
        /*DensityVolume volume = new DensityVolume(16, noiseSettings.height(), 16, minX, noiseSettings.minY(), minZ);
        try (NoiseChunk nc = new NoiseChunk(randomState, volume, net.minecraft.util.context.ContextMap.EMPTY,
                settings.noiseRouter().finalDensity(), settings.aquifers().orElse(null), fluid)) {
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++) {
                    var c = nc.prepareColumn(x, z);
                    int col = z << 4 | x;
                    for (int i = c.topIndexY(); i >= 0; i--)
                        if (scan(c.getBlockForIndex(i), c.blockY(i), col, ground, water)) break;
                }
        }
        *///?} else if >=26.3 {
        DensityVolume volume = new DensityVolume(16, noiseSettings.height(), 16, minX, noiseSettings.minY(), minZ);
        try (NoiseChunk noiseChunk = new NoiseChunk(randomState, null, settings, fluid, Blender.empty(), volume)) {
            Aquifer aquifer = noiseChunk.aquifer();
            DensitySampler.Bound finalDensity = noiseChunk.cachingSamplers().get(settings.noiseRouter().finalDensity());
            try (ScopedDensityBuffer buffer = finalDensity.sampleVolume(noiseChunk.volume())) {
                for (int z = 0; z < 16; z++) {
                    int blockZ = volume.blockZ(z);
                    for (int x = 0; x < 16; x++) {
                        int blockX = volume.blockX(x);
                        int col = z << 4 | x;
                        for (int y = volume.sizeY() - 1; y >= 0; y--) {
                            int blockY = volume.blockY(y);
                            float density = buffer.get(volume.indexUnchecked(x, y, z));
                            BlockState base = aquifer.computeSubstance(blockX, blockY, blockZ, density);
                            if (scan(base == null ? defaultState : base, blockY, col, ground, water)) break;
                        }
                    }
                }
            }
        }
        //?} else {
        /*int cellHeight = noiseSettings.getCellHeight();
        int cellWidth = noiseSettings.getCellWidth();
        if (cellWidth <= 0 || 16 % cellWidth != 0) return false;
        int cellMinY = Mth.floorDiv(noiseSettings.minY(), cellHeight);
        int cellCountY = Mth.floorDiv(noiseSettings.height(), cellHeight);
        if (cellCountY <= 0) return false;
        int cellCountXZ = 16 / cellWidth;
        int[] remaining = new int[cellCountXZ * cellCountXZ];
        Arrays.fill(remaining, cellWidth * cellWidth);
        int total = 256;
        ChunkNoise noiseChunk = build(cellCountXZ, randomState, minX, minZ, noiseSettings, settings, fluid);
        noiseChunk.initializeForFirstCellX();
        for (int cellX = 0; cellX < cellCountXZ && total > 0; cellX++) {
            noiseChunk.advanceCellX(cellX);
            for (int cellZ = 0; cellZ < cellCountXZ; cellZ++) {
                int group = cellX * cellCountXZ + cellZ;
                for (int cellY = cellCountY - 1; cellY >= 0 && remaining[group] > 0; cellY--) {
                    noiseChunk.selectCellYZ(cellY, cellZ);
                    for (int yInCell = cellHeight - 1; yInCell >= 0 && remaining[group] > 0; yInCell--) {
                        int posY = (cellMinY + cellY) * cellHeight + yInCell;
                        noiseChunk.updateForY(posY, (double) yInCell / cellHeight);
                        for (int xInCell = 0; xInCell < cellWidth; xInCell++) {
                            int blockX = minX + cellX * cellWidth + xInCell;
                            boolean touched = false;
                            for (int zInCell = 0; zInCell < cellWidth; zInCell++) {
                                int blockZ = minZ + cellZ * cellWidth + zInCell;
                                int col = (cellZ * cellWidth + zInCell) << 4 | (cellX * cellWidth + xInCell);
                                if (done[col]) continue;
                                if (!touched) {
                                    noiseChunk.updateForX(blockX, (double) xInCell / cellWidth);
                                    touched = true;
                                }
                                noiseChunk.updateForZ(blockZ, (double) zInCell / cellWidth);
                                BlockState state = noiseChunk.state();
                                if (scan(state == null ? defaultState : state, posY, col, ground, water)) {
                                    done[col] = true;
                                    remaining[group]--;
                                    total--;
                                }
                            }
                        }
                    }
                }
            }
            noiseChunk.swapSlices();
        }
        noiseChunk.stopInterpolation();
        *///?}
        for (int i = 0; i < 256; i++) if (water[i] == NONE) water[i] = ground[i];
        return true;
    }

    /** One column the way getBaseColumn builds it (a one-cell NoiseChunk), with the cheaper wrap; out = {ground, water}. False when it cannot. */
    static boolean column(ChunkGenerator generator, net.minecraft.world.level.LevelHeightAccessor level, RandomState randomState, int x, int z, int[] out) {
        //? if >=26.3 {
        return false;
        //?} else {
        /*if (!(generator instanceof NoiseBasedChunkGenerator noiseGen)) return false;
        NoiseGeneratorSettings settings = noiseGen.generatorSettings().value();
        NoiseSettings noiseSettings = settings.noiseSettings().clampToHeightAccessor(level);
        int cellHeight = noiseSettings.getCellHeight(), cellWidth = noiseSettings.getCellWidth();
        int cellMinY = Mth.floorDiv(noiseSettings.minY(), cellHeight);
        int cellCountY = Mth.floorDiv(noiseSettings.height(), cellHeight);
        if (noiseSettings.height() <= 0 || cellCountY <= 0 || cellWidth <= 0) return false;
        Aquifer.FluidPicker fluid = ((NoiseBasedChunkGeneratorAccessor) (Object) noiseGen).countryroads$globalFluidPicker().get();
        BlockState defaultState = settings.defaultBlock();
        int cellX = Math.floorDiv(x, cellWidth), cellZ = Math.floorDiv(z, cellWidth);
        int xInCell = Math.floorMod(x, cellWidth), zInCell = Math.floorMod(z, cellWidth);
        int[] ground = {level.getMinY()}, water = {NONE};
        ChunkNoise noiseChunk = build(1, randomState, cellX * cellWidth, cellZ * cellWidth, noiseSettings, settings, fluid);
        noiseChunk.initializeForFirstCellX();
        noiseChunk.advanceCellX(0);
        boolean found = false;
        for (int cellY = cellCountY - 1; cellY >= 0 && !found; cellY--) {
            noiseChunk.selectCellYZ(cellY, 0);
            for (int yInCell = cellHeight - 1; yInCell >= 0; yInCell--) {
                int posY = (cellMinY + cellY) * cellHeight + yInCell;
                noiseChunk.updateForY(posY, (double) yInCell / cellHeight);
                noiseChunk.updateForX(x, (double) xInCell / cellWidth);
                noiseChunk.updateForZ(z, (double) zInCell / cellWidth);
                BlockState state = noiseChunk.state();
                if (scan(state == null ? defaultState : state, posY, 0, ground, water)) {
                    found = true;
                    break;
                }
            }
        }
        noiseChunk.stopInterpolation();
        out[0] = ground[0];
        out[1] = water[0] == NONE ? ground[0] : water[0];
        return true;
        *///?}
    }

    //? if <1.21.2 {
    /*static ColumnEngine engine(ChunkGenerator generator, net.minecraft.world.level.LevelHeightAccessor level, RandomState randomState) {
        if (!(generator instanceof NoiseBasedChunkGenerator noiseGen)) return null;
        NoiseGeneratorSettings settings = noiseGen.generatorSettings().value();
        return ColumnEngine.create(randomState, settings, settings.noiseSettings().clampToHeightAccessor(level), level.getMinY(),
            ((NoiseBasedChunkGeneratorAccessor) (Object) noiseGen).countryroads$globalFluidPicker().get(), MARKER.get());
    }
    *///?}
    //? if >=26.4 {
    /*static ColumnEngine engine(ChunkGenerator generator, net.minecraft.world.level.LevelHeightAccessor level, RandomState randomState, java.util.concurrent.ConcurrentHashMap<Long, float[]> tiles) {
        if (!(generator instanceof NoiseBasedChunkGenerator noiseGen)) return null;
        NoiseGeneratorSettings settings = noiseGen.generatorSettings().value();
        return ColumnEngine.create(randomState, settings, settings.noiseSettings().clampToHeightAccessor(level), level.getMinY(),
            ((NoiseBasedChunkGeneratorAccessor) (Object) noiseGen).countryroads$globalFluidPicker().get(), tiles);
    }
    *///?}

    /** Same test as the single-column scan; true when this block is the ground (column finished). */
    private static boolean scan(BlockState state, int y, int col, int[] ground, int[] water) {
        if (state == null) {
            ground[col] = y;
            return true;
        }
        if (state.isAir()) return false;
        if (!state.getFluidState().isEmpty()) {
            if (water[col] == NONE) water[col] = y;
            return false;
        }
        ground[col] = y;
        return true;
    }

    //? if <26.3 {
    /*// BeardifierMarker is not accessible; its unit codec decodes to the one instance NoiseChunk.wrap looks for
    private static final java.util.function.Supplier<DensityFunctions.BeardifierOrMarker> MARKER = new java.util.function.Supplier<>() {
        private volatile DensityFunctions.BeardifierOrMarker marker;

        @Override
        public DensityFunctions.BeardifierOrMarker get() {
            var m = marker;
            if (m == null) {
                Object raw = DensityFunctions.BeardifierOrMarker.CODEC.codec();
                com.mojang.serialization.Codec<?> codec = raw instanceof com.mojang.serialization.MapCodec<?> mapCodec ? mapCodec.codec() : (com.mojang.serialization.Codec<?>) raw;
                m = (DensityFunctions.BeardifierOrMarker) codec.parse(com.mojang.serialization.JsonOps.INSTANCE, new com.google.gson.JsonObject()).result().orElseThrow();
                marker = m;
            }
            return m;
        }
    };

    private static final class ChunkNoise extends NoiseChunk {
        ChunkNoise(int cellCountXZ, RandomState randomState, int minX, int minZ, NoiseSettings noiseSettings, NoiseGeneratorSettings settings,
                   Aquifer.FluidPicker fluid) {
            super(cellCountXZ, randomState, minX, minZ, noiseSettings, MARKER.get(), settings, fluid, Blender.empty());
        }

        BlockState state() {
            return getInterpolatedState();
        }

        private java.util.IdentityHashMap<net.minecraft.world.level.levelgen.DensityFunction, net.minecraft.world.level.levelgen.DensityFunction> ids;

        /^*
         * Vanilla's wrap memoises every node in a HashMap keyed by deep records: hashing one walks its whole subtree, and
         * the graph is walked as an expanded tree (each named function once per reference), which under Terralith +
         * Tectonic was most of a column's cost. With HolderHolderMixin each named function is mapped once per build, so
         * equal nodes are the same instance and an identity memo in front of vanilla's own wrapNew gives the same
         * wrappers vanilla would. Runs during super(): no field initialiser for ids.
         ^/
        @Override
        protected net.minecraft.world.level.levelgen.DensityFunction wrap(net.minecraft.world.level.levelgen.DensityFunction f) {
            if (!FAST_WRAP) return super.wrap(f);
            if (ids == null) ids = new java.util.IdentityHashMap<>();
            var w = ids.get(f);
            if (w == null) {
                // markers keep vanilla's equality memo: the second pass over finalDensity (cacheAllInCell) rebuilds each
                // marker as a new record that must land on the wrapper made in the first pass
                w = f instanceof DensityFunctions.MarkerOrMarked ? super.wrap(f)
                    : ((io.github.profetgit.countryroads.mixin.NoiseChunkInvoker) (Object) this).countryroads$wrapNew(f);
                ids.put(f, w);
            }
            return w;
        }
    }


    /^* Set while a ChunkNoise is built: HolderHolderMixin's per-build memo (holder -> mapped function). ^/
    public static final ThreadLocal<java.util.IdentityHashMap<Object, net.minecraft.world.level.levelgen.DensityFunction>> DAG = new ThreadLocal<>();

    private static ChunkNoise build(int cellCountXZ, RandomState randomState, int minX, int minZ, NoiseSettings noiseSettings, NoiseGeneratorSettings settings,
                                    Aquifer.FluidPicker fluid) {
        if (FAST_WRAP) DAG.set(new java.util.IdentityHashMap<>());
        try {
            return new ChunkNoise(cellCountXZ, randomState, minX, minZ, noiseSettings, settings, fluid);
        } finally {
            DAG.remove();
        }
    }
    *///?}
}
