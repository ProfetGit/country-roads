package io.github.profetgit.countryroads.compat;

import net.minecraft.world.level.levelgen.RandomState;

/** A terrain mod's own heightmap, read instead of building a noise column. */
public interface TerrainCompat {
    /** ground: top solid block, water: top fluid block (ground when dry), both in blocks. */
    record Column(int ground, int water) {}

    Column at(int x, int z);

    /** True when the heightmap gives the noise column's own heights, so it may also answer structure replays' height queries. */
    default boolean matchesNoiseColumn() {
        return false;
    }

    /** The heightmap behind this world's terrain, or null when there is none to read. */
    static TerrainCompat of(RandomState randomState) {
        TerrainCompat t = UltraTerraForged.of(randomState);
        return t != null ? t : ReTerraForged.of(randomState);
    }
}
