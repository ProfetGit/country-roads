package io.github.profetgit.countryroads.compat;

import io.github.profetgit.countryroads.world.FastHeights;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * YUNG's Better Mineshafts gives each mineshaft an entrance piece 49 blocks square, from its underground start up to the
 * build limit. What it builds is decided from the surface when the piece is placed: nothing, or a 5x5 shaft that stays
 * under the ground and one 5 wide tunnel out to where the land falls 6 blocks below it. This works that out from the
 * predicted heights, so a road is cut only there.
 */
public final class BetterMineshafts {
    private BetterMineshafts() {}

    public static final String NAMESPACE = "bettermineshafts";

    /** The pieces with each entrance cut down to what it builds; those shaft and tunnel boxes also go into {@code entrances}. */
    public static List<BoundingBox> boxes(List<BoundingBox> pieces, ServerLevel level, ChunkGenerator generator, RandomState randomState, List<BoundingBox> entrances) {
        List<BoundingBox> out = new ArrayList<>();
        for (BoundingBox b : pieces) {
            if (b.maxY() < level.getMaxY()) out.add(b);
            else entrance((b.minX() + b.maxX()) / 2, b.minY(), (b.minZ() + b.maxZ()) / 2, level, generator, randomState, entrances);
        }
        out.addAll(entrances);
        return out;
    }

    private static void entrance(int x, int start, int z, ServerLevel level, ChunkGenerator generator, RandomState randomState, List<BoundingBox> out) {
        FastHeights.with(() -> {
            int low = Integer.MAX_VALUE;
            for (int[] o : new int[][]{{0, 0}, {-2, -2}, {-2, 2}, {2, -2}, {2, 2}})
                low = Math.min(low, surface(x + o[0], z + o[1], level, generator, randomState));
            // the mod wants 60 and a fall of 6; one less of each, as a predicted height can be a block off
            if (low < 59) return null;
            // the mask clears from 3 above a box down: this leaves a road on the ground over the shaft or tunnel, and
            // takes one that digs below the lowest ground there
            int top = low - 4;
            boolean found = false;
            for (int ring = 0; ring < 3 && !found; ring++) {
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    for (int reach = ring * 8 + 3; reach <= ring * 8 + 9; reach += 2) {
                        if (surface(x + d.getStepX() * reach, z + d.getStepZ() * reach, level, generator, randomState) > low - 5) continue;
                        int end = reach + 3;
                        int wx = 2 * Math.abs(d.getStepZ()), wz = 2 * Math.abs(d.getStepX());
                        out.add(BoundingBox.fromCorners(new BlockPos(x - wx, low - 6, z - wz),
                            new BlockPos(x + d.getStepX() * end + wx, top, z + d.getStepZ() * end + wz)));
                        found = true;
                        break;
                    }
                }
            }
            if (found) out.add(new BoundingBox(x - 2, start, z - 2, x + 2, top, z + 2));
            return null;
        });
    }

    /** The highest block of the column, water included, as the mod reads it. */
    private static int surface(int x, int z, ServerLevel level, ChunkGenerator generator, RandomState randomState) {
        return generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, randomState) - 1;
    }
}
