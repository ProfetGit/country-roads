package io.github.profetgit.countryroads.paint;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Road surface designs. With {@code Config.Gen.roadVariety} every road between two villages gets one from its own seed
 * (about half stay the plain lane); a biome a design does not suit keeps its own look at the design's width.
 * Dev: {@code -Dcountryroads.style=lane|track|paved|gravel|brick|trail} forces one everywhere.
 */
public enum RoadStyle {
    LANE(1.75, 1.0, null, true),
    TRACK(1.75, 1.0, null, false),
    PAVED(2.75, 0.55, Blocks.COBBLESTONE_SLAB, true),
    GRAVEL(1.75, 1.0, null, true),
    BRICK(2.25, 0.5, Blocks.MUD_BRICK_SLAB, false),
    TRAIL(1.0, 0.5, null, false);

    /** Half-width at the two-sine wobble's centre, and how much of that wobble it keeps (1 = today's lane). */
    public final double hwBase, wobble;
    /** Half-step slab for this style, or null to keep the biome palette's own ({@code Surface.step()}). */
    public final Block step;
    /** Whether loose pebbles (the lane's stone buttons) scatter on this style's stony/dirt blocks. */
    public final boolean pebbles;

    RoadStyle(double hwBase, double wobble, Block step, boolean pebbles) {
        this.hwBase = hwBase;
        this.wobble = wobble;
        this.step = step;
        this.pebbles = pebbles;
    }

    /** Forced from the dev flag for this JVM (null without it). */
    public static final RoadStyle FORCED = System.getProperty("countryroads.style") == null ? null : parse(System.getProperty("countryroads.style"));

    /** The design of a road: the same in every run and every chunk. Footpaths only between near villages, paving only on longer roads. */
    public static RoadStyle of(io.github.profetgit.countryroads.plan.Edge e, boolean variety) {
        if (FORCED != null) return FORCED;
        if (!variety) return LANE;
        long h = e.seed() * 0xBF58476D1CE4E5B9L;
        int r = (int) ((h ^ h >>> 31) >>> 20 & 0xffff) % 100;
        double len = e.length();
        if (r < 45) return LANE;
        if (r < 63) return TRACK;
        if (r < 77) return GRAVEL;
        if (r < 90) return len < 600 ? TRAIL : PAVED;
        return len < 600 ? TRACK : BRICK;
    }

    /** Whether the design's blocks suit a biome's palette; where not, the road keeps the biome's own look. */
    boolean fits(Palette.Surface pal) {
        boolean dry = pal == Palette.DESERT || pal == Palette.BADLANDS;
        return switch (this) {
            case LANE -> true;
            case TRACK, TRAIL -> pal != Palette.SNOWY && pal != Palette.STONY && !dry;
            case PAVED, GRAVEL -> !dry;
            case BRICK -> pal != Palette.SNOWY && pal != Palette.STONY;
        };
    }

    private static RoadStyle parse(String s) {
        for (RoadStyle r : values()) if (r.name().equalsIgnoreCase(s)) return r;
        return LANE;
    }
}
