package io.github.profetgit.countryroads.compat;

import io.github.profetgit.countryroads.CountryRoads;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * ReTerraForged (mod id {@code reterraforged}, LGPL) generates terrain in tiles of 8x8 chunks and blocks until a tile
 * is ready. A NoiseChunk wider than one cell (1.21.1) makes it build the whole tile, so batched sampling froze world
 * creation; a noise column is safe but costs the whole density function at every height. One {@code applyCell} without
 * tile loading is the same surface. Reflection only, as for {@link UltraTerraForged}: any mismatch leaves the caller on
 * the noise-column path. {@code -Dcountryroads.rtfCompat=false} turns it off for tests.
 */
public final class ReTerraForged implements TerrainCompat {
    private static final boolean ENABLED = !"false".equals(System.getProperty("countryroads.rtfCompat"));
    private static final String PKG = "raccoonman.reterraforged.world.worldgen.";

    private final Object lookup, levels;
    private final Method apply, scale, reset;
    private final Field height;
    private final int waterY;
    private final ThreadLocal<Object> cell;

    private ReTerraForged(Object lookup, Object levels, Method apply, Method scale, Method reset, Field height, int waterY,
                          java.lang.reflect.Constructor<?> newCell) {
        this.lookup = lookup;
        this.levels = levels;
        this.apply = apply;
        this.scale = scale;
        this.reset = reset;
        this.height = height;
        this.waterY = waterY;
        this.cell = ThreadLocal.withInitial(() -> {
            try {
                return newCell.newInstance();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /**
     * ReTerraForged's per-thread switches: inside "base column" scope anything that samples terrain reads single cells
     * instead of waiting for a whole tile to be built (26.3; absent on 1.21.1, where only wide NoiseChunks do that).
     * Inside "structure generation" scope its own placement rules read finished tile heights, as for real structures.
     */
    private static final class Switches {
        static final Method NO_TILES = find("beginBaseColumn"), NO_TILES_END = find("endBaseColumn");
        static final Method STRUCTURE = find("beginStructureGeneration"), STRUCTURE_END = find("endStructureGeneration");

        private static Method find(String name) {
            if (!CountryRoads.modLoaded.test("reterraforged")) return null;
            try {
                return Class.forName(PKG + "cell.heightmap.WorldLookup", false, ReTerraForged.class.getClassLoader()).getMethod(name);
            } catch (ReflectiveOperationException | LinkageError e) {
                return null;
            }
        }
    }

    private static void call(Method m) {
        try {
            m.invoke(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Runs work that only rehearses generation: it must not make the terrain mod build tiles and wait for them. */
    public static <T> T withoutTiles(java.util.function.Supplier<T> work) {
        if (Switches.NO_TILES == null || Switches.NO_TILES_END == null) return work.get();
        call(Switches.NO_TILES);
        try {
            return work.get();
        } finally {
            call(Switches.NO_TILES_END);
        }
    }

    private static final boolean EXACT_VILLAGES = !"false".equals(System.getProperty("countryroads.rtfExactVillages"));

    /** True when village checks have to be confirmed under {@link #asStructureGeneration}. */
    public static boolean ruled() {
        return EXACT_VILLAGES && Switches.STRUCTURE != null && Switches.STRUCTURE_END != null;
    }

    /**
     * Runs a village check as real structure generation does: its mountain rule reads finished tile heights, which the
     * rough ones get wrong for some villages. Builds terrain tiles, so only for candidates worth it ({@link #ruled}).
     */
    public static <T> T asStructureGeneration(java.util.function.Supplier<T> work) {
        call(Switches.STRUCTURE);
        try {
            return work.get();
        } finally {
            call(Switches.STRUCTURE_END);
        }
    }

    /** The heightmap of this world's generator, or null when the world is not ReTerraForged's (or the mod's API differs). */
    static ReTerraForged of(RandomState randomState) {
        if (!ENABLED || !CountryRoads.modLoaded.test("reterraforged")) return null;
        try {
            ClassLoader loader = randomState.getClass().getClassLoader();
            Class<?> state = Class.forName(PKG + "RTFRandomState", false, loader);
            if (!state.isInstance(randomState)) return null;
            Object ctx = state.getMethod("generatorContext").invoke(randomState);
            if (ctx == null) return null;
            Object lookup = ctx.getClass().getField("lookup").get(ctx);
            Object levels = ctx.getClass().getField("levels").get(ctx);
            // below a world height of 256 its density function rounds the surface differently
            if (levels.getClass().getField("worldHeight").getInt(levels) < 256) return null;
            Class<?> cellClass = Class.forName(PKG + "cell.Cell", true, ctx.getClass().getClassLoader());
            Method apply = lookup.getClass().getMethod("applyCell", cellClass, int.class, int.class, boolean.class, boolean.class);
            return new ReTerraForged(lookup, levels, apply, levels.getClass().getMethod("scale", float.class), cellClass.getMethod("reset"),
                cellClass.getField("height"), levels.getClass().getField("waterY").getInt(levels), cellClass.getConstructor());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            CountryRoads.LOG.warn("ReTerraForged detected but its heightmap is not reachable ({}); using the noise column", e.toString());
            return null;
        }
    }

    /** The same surface to the block for all but about 0.2% of columns (carved sea floor). */
    @Override
    public boolean matchesNoiseColumn() {
        return true;
    }

    @Override
    public Column at(int x, int z) {
        try {
            Object c = cell.get();
            reset.invoke(c);
            apply.invoke(lookup, c, x, z, false, false);
            int ground = (Integer) scale.invoke(levels, height.getFloat(c));
            return new Column(ground, Math.max(ground, waterY));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
