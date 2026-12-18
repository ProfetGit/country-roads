package io.github.profetgit.countryroads.dev;

import io.github.profetgit.countryroads.paint.Palette;
import io.github.profetgit.countryroads.paint.RoadStyle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Road-design spike (2026-11-18): a flat comparison canvas, one straight strip per style side by side, so all 5 new
 * designs (plus LANE, today's road, as a reference) sit under one camera without needing real worldgen or villages
 * (which is also what made the first attempt's width check inconclusive: the test spot sat inside a village
 * connector's ease zone). Dev-only tool, never released: {@code /countryroads stylestrips}, run standing where the
 * strips should start (their origin corner); flattens its own canvas first, regardless of the real terrain there.
 */
public final class StyleStrips {
    private StyleStrips() {}

    public static final RoadStyle[] STYLES = {RoadStyle.LANE, RoadStyle.TRACK, RoadStyle.PAVED, RoadStyle.GRAVEL, RoadStyle.BRICK, RoadStyle.TRAIL};
    /** Far enough apart that an eye-level camera on one strip does not read the next one, close enough to pregen fast. */
    public static final int SPACING = 22, LEN = 48, MARGIN = 5;

    public static int centerX(int originX, int k) {
        return originX + k * SPACING;
    }

    private static long hash(int x, int z) {
        long h = x * 341873128712L + z * 132897987541L;
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        return h;
    }

    public static String paint(ServerLevel level, int ox, int oy, int oz) {
        Holder<Biome> biome = level.getBiome(new BlockPos(ox, oy, oz));
        Palette.Surface pal = Palette.surface(biome);
        StringBuilder out = new StringBuilder("CR-STYLESTRIPS origin=").append(ox).append(',').append(oy).append(',').append(oz)
            .append(" len=").append(LEN).append(" spacing=").append(SPACING);
        for (int k = 0; k < STYLES.length; k++) {
            RoadStyle style = STYLES[k];
            int cx = centerX(ox, k);
            out.append(" | ").append(style.name().toLowerCase()).append("@x=").append(cx);
            // flatten only this strip's own band, so natural grass stays between strips (no single wide platform)
            int bandHalf = MARGIN + (int) Math.ceil(style.hwBase + style.wobble * 0.53);
            for (int x = cx - bandHalf; x <= cx + bandHalf; x++)
                for (int z = oz - 1; z <= oz + LEN; z++) {
                    for (int y = oy + 1; y <= oy + 7; y++) level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
                    level.setBlock(new BlockPos(x, oy, z), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
                    for (int y = oy - 1; y >= oy - 3; y--) level.setBlock(new BlockPos(x, y, z), Blocks.DIRT.defaultBlockState(), 3);
                }
            for (int z = 0; z < LEN; z++) {
                int zz = oz + z;
                double wob = 0.35 * Math.sin(z * 0.045) + 0.18 * Math.sin(z * 0.13);
                float hw = (float) (style.hwBase + style.wobble * wob);
                int half = (int) Math.ceil(hw) + 1;
                for (int dx = -half; dx <= half; dx++) {
                    float dist = Math.abs(dx);
                    float in = hw - dist;
                    if (in < -0.6f) continue;
                    int x = cx + dx;
                    long h = hash(x, zz);
                    BlockState natural = Blocks.GRASS_BLOCK.defaultBlockState();
                    BlockState surf = Palette.surface(style, pal, in, dist, hw, h, natural, true);
                    // a flat strip has no real height change to justify a half-step slab (that is driven by the
                    // planner's terrain data on a real road, not random noise): just the plain surface block here
                    level.setBlock(new BlockPos(x, oy, zz), surf, 3);
                    if (style.pebbles && Palette.pebbly(surf) && ((h >>> 50) & 1023) < (in < 1f ? 120 : 30)) {
                        level.setBlock(new BlockPos(x, oy + 1, zz), Palette.pebble((int) (h >>> 12)), 3);
                    } else if (style == RoadStyle.TRACK && hw > 0.05f && dist / hw < 0.28f && surf.is(Blocks.GRASS_BLOCK) && ((h >>> 54) & 1023) < 90) {
                        level.setBlock(new BlockPos(x, oy + 1, zz), Blocks.SHORT_GRASS.defaultBlockState(), 3);
                    }
                }
            }
        }
        return out.toString();
    }
}
