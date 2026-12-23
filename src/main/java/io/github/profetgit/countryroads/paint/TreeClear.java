package io.github.profetgit.countryroads.paint;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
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
    /** Bigger log groups (a giant modded tree, a grove whose crowns touch) are not felled whole: see {@link #remnants}. */
    static final int MAX_LOGS = 1024;
    /** How far from the cut a felled tree may reach: its own crown, not the next tree along. */
    static final int REACH = 16, BELOW = 8;

    private TreeClear() {}

    /** Logs of one painted chunk the felling skipped (trees too big): checked for floating pieces after the paint. */
    public static final class Cuts {
        final Set<BlockPos> big = new HashSet<>();
        final java.util.List<BlockPos> cut = new java.util.ArrayList<>();
    }

    static boolean wood(BlockState s) {
        return io.github.profetgit.countryroads.gen.GenContext.woody(s);
    }

    public static void fell(ServerLevel level, BlockPos start) {
        fell(level, start, null);
    }

    /**
     * The whole tree the log at start belongs to, 26-connected (branches dip below their joints and touch diagonally),
     * within REACH sideways and BELOW down of the cut. A tree that is too big stays; the painter cuts only what is in
     * the road's way and {@link #remnants} takes what is left floating.
     */
    public static void fell(ServerLevel level, BlockPos start, Cuts cuts) {
        if (cuts != null && cuts.big.contains(start)) {
            cuts.cut.add(start.immutable());
            return;
        }
        Set<BlockPos> logs = new HashSet<>();
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        todo.add(start.immutable());
        while (!todo.isEmpty() && logs.size() < MAX_LOGS) {
            BlockPos p = todo.poll();
            if (!logs.add(p)) continue;
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos q = p.offset(dx, dy, dz);
                        if (Math.abs(q.getX() - start.getX()) > REACH || Math.abs(q.getZ() - start.getZ()) > REACH || q.getY() < start.getY() - BELOW) continue;
                        if (!logs.contains(q) && wood(level.getBlockState(q))) todo.add(q);
                    }
        }
        if (logs.size() >= MAX_LOGS) {
            if (cuts != null) {
                cuts.big.addAll(logs);
                cuts.cut.add(start.immutable());
            }
            return;
        }
        removeWithLeaves(level, logs);
    }

    /**
     * After a road was painted into a finished chunk: the wood left beside each cut through a tree too big to fell that
     * no longer rests on anything (no block of it stands on solid ground, as the road check counts a floating tree) is
     * removed with its natural leaves. Returns how many logs went.
     */
    public static int remnants(ServerLevel level, Cuts cuts) {
        if (cuts == null || cuts.cut.isEmpty()) return 0;
        Set<BlockPos> seen = new HashSet<>();
        int gone = 0;
        for (BlockPos c : cuts.cut)
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos q = c.offset(dx, dy, dz);
                        if (seen.contains(q) || !wood(level.getBlockState(q))) continue;
                        Set<BlockPos> group = new HashSet<>();
                        if (!floating(level, q, group, seen)) continue;
                        removeWithLeaves(level, group);
                        gone += group.size();
                    }
        return gone;
    }

    /** The wood group at start (into group); true when no block of it rests on solid ground or touches a building. */
    private static boolean floating(ServerLevel level, BlockPos start, Set<BlockPos> group, Set<BlockPos> seen) {
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        todo.add(start);
        boolean supported = false;
        while (!todo.isEmpty()) {
            BlockPos p = todo.poll();
            if (!group.add(p)) continue;
            seen.add(p);
            if (group.size() > 4 * MAX_LOGS) return false;
            BlockState below = level.getBlockState(p.below());
            if (!wood(below) && !below.is(BlockTags.LEAVES) && PaintRules.solid(below)) supported = true;
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos q = p.offset(dx, dy, dz);
                        if (group.contains(q)) continue;
                        BlockState s = level.getBlockState(q);
                        if (wood(s)) todo.add(q);
                        // logs built into planks, walls or fences are a building's beams, not a tree
                        else if (!s.is(BlockTags.LEAVES) && io.github.profetgit.countryroads.retro.Retrofit.isCrafted(s)) supported = true;
                    }
        }
        return !supported;
    }

    private static void removeWithLeaves(ServerLevel level, Set<BlockPos> logs) {
        Set<BlockPos> leaves = new HashSet<>();
        Set<BlockPos> modded = new HashSet<>();
        for (BlockPos log : logs)
            for (BlockPos q : BlockPos.betweenClosed(log.offset(-4, -2, -4), log.offset(4, 4, 4))) {
                BlockState s = level.getBlockState(q);
                if (natural(s) && vanilla(s) && s.getValue(LeavesBlock.DISTANCE) <= 6) leaves.add(q.immutable());
            }
        for (BlockPos log : logs)
            if (!vanilla(level.getBlockState(log))) modded.add(log);
        leaves.addAll(crown(level, logs));
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        io.github.profetgit.countryroads.world.RoadColumns.own(() -> {
            for (BlockPos q : leaves) level.setBlock(q, Blocks.AIR.defaultBlockState(), flags);
            for (BlockPos q : logs) level.setBlock(q, Blocks.AIR.defaultBlockState(), flags);
            // another mod's wood can have parts hanging on it that are not logs (Dynamic Trees' thick trunks): let them notice
            for (BlockPos q : modded)
                if (level.hasChunkAt(q.offset(-1, 0, -1)) && level.hasChunkAt(q.offset(1, 0, 1)) && touchesModded(level, q)) level.updateNeighborsAt(q, Blocks.AIR);
        });
    }

    private static boolean touchesModded(ServerLevel level, BlockPos p) {
        for (Direction d : Direction.values()) {
            BlockState s = level.getBlockState(p.relative(d));
            if (!s.isAir() && !vanilla(s)) return true;
        }
        return false;
    }

    private static boolean natural(BlockState s) {
        return s.is(BlockTags.LEAVES) && s.hasProperty(LeavesBlock.PERSISTENT) && !s.getValue(LeavesBlock.PERSISTENT);
    }

    /** Vanilla blocks only: another mod may give the leaves' distance property its own meaning (Dynamic Trees: 7 is beside a branch). */
    public static boolean vanilla(BlockState s) {
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getNamespace().equals("minecraft");
    }

    /**
     * Another mod's natural leaves that hang on these logs: reached from them through at most 6 such leaves, and not
     * from any log that stays.
     */
    private static Set<BlockPos> crown(ServerLevel level, Set<BlockPos> logs) {
        Set<BlockPos> crown = spread(level, logs, logs, null);
        if (crown.isEmpty()) return crown;
        Set<BlockPos> others = new HashSet<>();
        spread(level, crown, logs, others);
        crown.removeAll(spread(level, others, logs, null));
        return crown;
    }

    /** Other mods' natural leaves within 6 face steps of from; standing (if given) collects the logs met that are not felled. */
    private static Set<BlockPos> spread(ServerLevel level, Set<BlockPos> from, Set<BlockPos> felled, Set<BlockPos> standing) {
        Set<BlockPos> found = new HashSet<>();
        java.util.List<BlockPos> edge = new java.util.ArrayList<>(from);
        for (int step = 0; step < 6 && !edge.isEmpty(); step++) {
            java.util.List<BlockPos> next = new java.util.ArrayList<>();
            for (BlockPos p : edge)
                for (Direction d : Direction.values()) {
                    BlockPos q = p.relative(d);
                    if (found.contains(q) || felled.contains(q)) continue;
                    // never loads a chunk; a log out there may hold the leaves on this side
                    if (!level.hasChunkAt(q)) {
                        if (standing != null) standing.add(q);
                        continue;
                    }
                    BlockState s = level.getBlockState(q);
                    if (natural(s) && !vanilla(s)) {
                        found.add(q);
                        next.add(q);
                    } else if (standing != null && wood(s)) standing.add(q);
                }
            edge = next;
        }
        return found;
    }

    /**
     * After a road is painted into a finished chunk: the natural leaves in and around it (out to 6 blocks) that no log
     * holds any more, by vanilla's own rule (a log within 6 steps through leaves), are removed, so a crown whose trunk
     * the road cut, or that stood on a felled tree's log, does not float. Never loads a chunk: leaves within 6 of a
     * neighbour that is not loaded stay (a log there may hold them). minY: the lowest the painter shaped. Returns how many leaves went.
     */
    public static int orphanLeaves(ServerLevel level, int cx, int cz, int minY) {
        int bx = cx << 4, bz = cz << 4;
        net.minecraft.world.level.chunk.LevelChunk[] near = new net.minecraft.world.level.chunk.LevelChunk[9];
        for (int i = 0; i < 9; i++) near[i] = level.getChunkSource().getChunkNow(cx - 1 + i % 3, cz - 1 + i / 3);
        if (near[4] == null) return 0;
        int x0 = bx - 12, z0 = bz - 12, x1 = bx + 27, z1 = bz + 27, top = minY;
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                var c = at(near, cx, cz, x, z);
                if (c != null) top = Math.max(top, c.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15));
            }
        it.unimi.dsi.fastutil.longs.LongOpenHashSet leaves = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(), loose = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue queue = new it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue();
        it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap dist = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = x0; x <= x1; x++)
            for (int z = z0; z <= z1; z++) {
                var c = at(near, cx, cz, x, z);
                if (c == null) continue;
                for (int y = minY; y <= top; y++) {
                    BlockState s = c.getBlockState(p.set(x, y, z));
                    if (s.is(BlockTags.LOGS)) {
                        long k = BlockPos.asLong(x, y, z);
                        dist.put(k, 0);
                        queue.enqueue(k);
                    } else if (s.is(BlockTags.LEAVES) && s.hasProperty(LeavesBlock.PERSISTENT) && !s.getValue(LeavesBlock.PERSISTENT)) {
                        // distance 7: the game itself already found no log near it (it would decay over the next minutes)
                        if (vanilla(s) && s.hasProperty(LeavesBlock.DISTANCE) && s.getValue(LeavesBlock.DISTANCE) >= LeavesBlock.DECAY_DISTANCE) loose.add(BlockPos.asLong(x, y, z));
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
            if (nearMissing(near, cx, cz, x, z)) continue;
            io.github.profetgit.countryroads.world.RoadColumns.own(() -> level.setBlock(p.set(x, BlockPos.getY(k), z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS));
            removed++;
        }
        return removed;
    }

    /** A log in a neighbour chunk that is not loaded could still hold this leaf (6 steps). */
    private static boolean nearMissing(net.minecraft.world.level.chunk.LevelChunk[] near, int cx, int cz, int x, int z) {
        for (int dx = -6; dx <= 6; dx += 6)
            for (int dz = -6; dz <= 6; dz += 6) {
                int qx = (x + dx) >> 4, qz = (z + dz) >> 4;
                if (Math.abs(qx - cx) <= 1 && Math.abs(qz - cz) <= 1 && near[(qx - cx + 1) + 3 * (qz - cz + 1)] == null) return true;
            }
        return false;
    }

    private static net.minecraft.world.level.chunk.LevelChunk at(net.minecraft.world.level.chunk.LevelChunk[] near, int cx, int cz, int x, int z) {
        return near[((x >> 4) - cx + 1) + 3 * ((z >> 4) - cz + 1)];
    }
}
