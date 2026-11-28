package io.github.profetgit.countryroads.paint;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Old worlds: a tree standing in the road is removed whole (connected logs, then the natural leaves around them),
 * never leaving a floating canopy. Player-placed leaves (persistent) are left alone.
 */
public final class TreeClear {
    static final int MAX_LOGS = 160;

    private TreeClear() {}

    public static void fell(ServerLevel level, BlockPos start) {
        Set<BlockPos> logs = new HashSet<>();
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        todo.add(start);
        while (!todo.isEmpty() && logs.size() < MAX_LOGS) {
            BlockPos p = todo.poll();
            if (!logs.add(p)) continue;
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = 0; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos q = p.offset(dx, dy, dz);
                        if (!logs.contains(q) && level.getBlockState(q).is(BlockTags.LOGS)) todo.add(q);
                    }
        }
        if (logs.size() >= MAX_LOGS) return;
        Set<BlockPos> leaves = new HashSet<>();
        for (BlockPos log : logs)
            for (BlockPos q : BlockPos.betweenClosed(log.offset(-4, -2, -4), log.offset(4, 4, 4))) {
                BlockState s = level.getBlockState(q);
                if (s.is(BlockTags.LEAVES) && s.hasProperty(LeavesBlock.PERSISTENT) && !s.getValue(LeavesBlock.PERSISTENT)
                    && s.getValue(LeavesBlock.DISTANCE) <= 6) leaves.add(q.immutable());
            }
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        for (BlockPos q : leaves) level.setBlock(q, Blocks.AIR.defaultBlockState(), flags);
        for (BlockPos q : logs) level.setBlock(q, Blocks.AIR.defaultBlockState(), flags);
    }

    /**
     * After a road is painted into a finished chunk: the natural leaves in and around it (out to 6 blocks) that no log
     * holds any more, by vanilla's own rule (a log within 6 steps through leaves), are removed, so a crown whose trunk
     * the road cut, or that stood on a felled tree's log, does not float. Only with the 3x3 chunks loaded (never loads
     * one). minY: the lowest the painter shaped. Returns how many leaves went.
     */
    public static int orphanLeaves(ServerLevel level, int cx, int cz, int minY) {
        int bx = cx << 4, bz = cz << 4;
        net.minecraft.world.level.chunk.LevelChunk[] near = new net.minecraft.world.level.chunk.LevelChunk[9];
        for (int i = 0; i < 9; i++) {
            near[i] = level.getChunkSource().getChunkNow(cx - 1 + i % 3, cz - 1 + i / 3);
            if (near[i] == null) return 0;
        }
        int x0 = bx - 12, z0 = bz - 12, x1 = bx + 27, z1 = bz + 27, top = minY;
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++)
                top = Math.max(top, at(near, cx, cz, x, z).getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15));
        it.unimi.dsi.fastutil.longs.LongOpenHashSet leaves = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(), loose = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue queue = new it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue();
        it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap dist = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                var c = at(near, cx, cz, x, z);
                for (int y = minY; y <= top; y++) {
                    BlockState s = c.getBlockState(p.set(x, y, z));
                    if (s.is(BlockTags.LOGS)) {
                        long k = BlockPos.asLong(x, y, z);
                        dist.put(k, 0);
                        queue.enqueue(k);
                    } else if (s.is(BlockTags.LEAVES) && s.hasProperty(LeavesBlock.PERSISTENT) && !s.getValue(LeavesBlock.PERSISTENT)) {
                        // distance 7: the game itself already found no log near it (it would decay over the next minutes)
                        if (s.hasProperty(LeavesBlock.DISTANCE) && s.getValue(LeavesBlock.DISTANCE) >= LeavesBlock.DECAY_DISTANCE) loose.add(BlockPos.asLong(x, y, z));
                        else leaves.add(BlockPos.asLong(x, y, z));
                    }
                }
            }
        while (!queue.isEmpty()) {
            long k = queue.dequeueLong();
            int d = dist.get(k);
            if (d >= 6) continue;
            int x = BlockPos.getX(k), y = BlockPos.getY(k), z = BlockPos.getZ(k);
            for (int dir = 0; dir < 6; dir++) {
                long q = BlockPos.asLong(x + (dir == 0 ? 1 : dir == 1 ? -1 : 0), y + (dir == 2 ? 1 : dir == 3 ? -1 : 0), z + (dir == 4 ? 1 : dir == 5 ? -1 : 0));
                if (leaves.contains(q) && !dist.containsKey(q)) {
                    dist.put(q, d + 1);
                    queue.enqueue(q);
                }
            }
        }
        int removed = 0;
        leaves.addAll(loose);
        for (long k : leaves) {
            if (dist.containsKey(k) && !loose.contains(k)) continue;
            int x = BlockPos.getX(k), z = BlockPos.getZ(k);
            if (x < bx - 6 || x > bx + 21 || z < bz - 6 || z > bz + 21) continue;
            level.setBlock(p.set(x, BlockPos.getY(k), z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            removed++;
        }
        return removed;
    }

    private static net.minecraft.world.level.chunk.LevelChunk at(net.minecraft.world.level.chunk.LevelChunk[] near, int cx, int cz, int x, int z) {
        return near[((x >> 4) - cx + 1) + 3 * ((z >> 4) - cz + 1)];
    }
}
