package io.github.profetgit.countryroads.paint;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Road surface designs for the 2026-11-18 variety spike (temperate biome only; dev flag, never released as is):
 * {@code -Dcountryroads.style=lane|track|paved|gravel|brick|trail}, default {@code lane} = today's unchanged road.
 */
public enum RoadStyle {
    LANE(1.75, 1.0, null, true),
    TRACK(1.75, 1.0, null, false),
    PAVED(2.75, 0.55, Blocks.COBBLESTONE_SLAB, true),
    GRAVEL(1.75, 1.0, null, true),
    BRICK(2.25, 0.5, Blocks.MUD_BRICK_SLAB, false),
    TRAIL(0.5, 0.6, null, false);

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

    /** Forced from the dev flag for this JVM; read once, never changes after startup. */
    public static final RoadStyle FORCED = parse(System.getProperty("countryroads.style", "lane"));

    private static RoadStyle parse(String s) {
        for (RoadStyle r : values()) if (r.name().equalsIgnoreCase(s)) return r;
        return LANE;
    }
}
