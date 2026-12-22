package io.github.profetgit.countryroads.dev;

import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.retro.Retrofit;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Dev: lays terrain slabs the way a terrain-slab mod does, to test house paths on them (the slabs come from a test mod). */
final class SlabCheck {
    private SlabCheck() {}

    /** slabify R [namespace] [carpet]: a bottom slab on natural ground beside a one-block step up (carpet: on every natural column). */
    static int slabify(CommandSourceStack src, int radius, String ns, boolean carpet) {
        DevCommands.queue(() -> {
            var level = src.getLevel();
            BlockPos at = BlockPos.containing(src.getPosition());
            for (int cx = (at.getX() - radius - 1) >> 4; cx <= (at.getX() + radius + 1) >> 4; cx++)
                for (int cz = (at.getZ() - radius - 1) >> 4; cz <= (at.getZ() + radius + 1) >> 4; cz++) level.getChunk(cx, cz);
            int[] dx = {1, -1, 0, 0}, dz = {0, 0, 1, -1};
            java.util.List<BlockPos> put = new java.util.ArrayList<>();
            java.util.List<BlockState> with = new java.util.ArrayList<>();
            int missing = 0;
            for (int x = at.getX() - radius; x <= at.getX() + radius; x++)
                for (int z = at.getZ() - radius; z <= at.getZ() + radius; z++) {
                    int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                    BlockState g = level.getBlockState(new BlockPos(x, top, z));
                    String name = name(g);
                    if (name == null || !level.getBlockState(new BlockPos(x, top + 1, z)).isAir()) continue;
                    boolean step = carpet;
                    for (int d = 0; d < 4 && !step; d++)
                        step = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + dx[d], z + dz[d]) - 1 == top + 1;
                    if (!step) continue;
                    var b = BuiltInRegistries.BLOCK.getOptional(Identifier.fromNamespaceAndPath(ns, name + "_slab"));
                    if (b.isEmpty()) {
                        missing++;
                        continue;
                    }
                    put.add(new BlockPos(x, top + 1, z));
                    with.add(b.get().defaultBlockState());
                }
            for (int i = 0; i < put.size(); i++) level.setBlock(put.get(i), with.get(i), 3);
            CountryRoads.LOG.info("CR-SLABIFY placed=" + put.size() + " missingBlock=" + missing + " ns=" + ns + " carpet=" + carpet + " r=" + radius + (with.isEmpty() ? "" : " terrainSlab=" + Retrofit.terrainSlab(with.get(0)) + " crafted=" + Retrofit.isCrafted(with.get(0))));
            return true;
        });
        return 1;
    }

    private static String name(BlockState g) {
        Block b = g.getBlock();
        if (g.is(Blocks.GRASS_BLOCK)) return "grass";
        if (g.is(Blocks.DIRT) || g.is(Blocks.COARSE_DIRT) || g.is(Blocks.PODZOL) || g.is(Blocks.MUD) || g.is(Blocks.ROOTED_DIRT)) return "dirt";
        if (g.is(Blocks.SAND)) return "sand";
        if (g.is(Blocks.RED_SAND)) return "red_sand";
        if (g.is(Blocks.GRAVEL)) return "gravel";
        if (g.is(Blocks.SNOW_BLOCK)) return "snow";
        if (g.is(BlockTags.BASE_STONE_OVERWORLD) && !Retrofit.isCrafted(g)) return "stone";
        return null;
    }

    /** patio X Z: a 7 x 7 floor of vanilla spruce slabs on the ground at X,Z (a player's patio: must stay untouched and be avoided). */
    static int patio(CommandSourceStack src, int x, int z, boolean check) {
        DevCommands.queue(() -> {
            var level = src.getLevel();
            int n = 0;
            for (int dx = -3; dx <= 3; dx++)
                for (int dz = -3; dz <= 3; dz++) {
                    if (check) {
                        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + dx, z + dz) - 1;
                        if (level.getBlockState(new BlockPos(x + dx, top, z + dz)).is(Blocks.SPRUCE_SLAB)) n++;
                        else CountryRoads.LOG.info("CR-PATIO missing " + (x + dx) + "," + top + "," + (z + dz) + " now " + level.getBlockState(new BlockPos(x + dx, top, z + dz)).getBlock().getDescriptionId());
                        continue;
                    }
                    int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + dx, z + dz) - 1;
                    level.setBlock(new BlockPos(x + dx, top + 1, z + dz), Blocks.SPRUCE_SLAB.defaultBlockState(), 3);
                    n++;
                }
            CountryRoads.LOG.info((check ? "CR-PATIO standing=" : "CR-PATIO placed=") + n + "/49 at " + x + "," + z);
            return true;
        });
        return 1;
    }
}
