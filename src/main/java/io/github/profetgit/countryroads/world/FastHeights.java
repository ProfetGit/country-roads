package io.github.profetgit.countryroads.world;

import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * While Country Roads replays a structure (village footprints, other structures, camps), NoiseBasedChunkGenerator's
 * getBaseHeight answers from the level's shared TerrainSampler: the same column (exact path, cached, batched per chunk)
 * instead of a fresh NoiseChunk per query. Real worldgen never sets the flag.
 */
public final class FastHeights {
    private FastHeights() {}

    public static final boolean ENABLED = !"false".equals(System.getProperty("countryroads.fastHeights"));
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    public static <T> T with(Supplier<T> work) {
        int[] d = DEPTH.get();
        d[0]++;
        try {
            return io.github.profetgit.countryroads.compat.ReTerraForged.withoutTiles(work);
        } finally {
            d[0]--;
        }
    }

    /** The base height, or Integer.MIN_VALUE to let vanilla compute it. */
    public static int height(ChunkGenerator generator, int x, int z, Heightmap.Types type, LevelHeightAccessor accessor, RandomState rs) {
        if (!ENABLED || DEPTH.get()[0] == 0) return Integer.MIN_VALUE;
        if (type != Heightmap.Types.WORLD_SURFACE_WG && type != Heightmap.Types.OCEAN_FLOOR_WG) return Integer.MIN_VALUE;
        if (!(accessor instanceof ServerLevel level) || level.getChunkSource().getGenerator() != generator || level.getChunkSource().randomState() != rs)
            return Integer.MIN_VALUE;
        TerrainSampler terrain = TerrainSampler.shared(level);
        if (!terrain.exact()) return Integer.MIN_VALUE;
        TerrainSampler.Sample s = terrain.sample(x, z);
        if (s.ground() <= level.getMinY()) return Integer.MIN_VALUE;
        return (type == Heightmap.Types.WORLD_SURFACE_WG ? Math.max(s.ground(), s.water()) : s.ground()) + 1;
    }
}
