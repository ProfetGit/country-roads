package io.github.profetgit.countryroads.world;

import com.mojang.serialization.Codec;
import java.util.Arrays;
import java.util.stream.LongStream;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Which columns of a chunk are road, saved with the chunk (Fabric attachment, our own chunk NBT key elsewhere: {@link Store}): bits 0-255 any road column, bits
 * 256-511 open-sky road (not a tunnel). Written once by the painter; read by perks at runtime, never needing a plan.
 */
public record RoadColumns(long[] bits) {
    public static final Codec<RoadColumns> CODEC = Codec.LONG_STREAM.xmap(s -> new RoadColumns(s.toArray()), r -> LongStream.of(r.bits));
    /** Where a chunk keeps its road columns; set by the loader entry. */
    public interface Store {
        RoadColumns get(ChunkAccess chunk);

        void set(ChunkAccess chunk, RoadColumns cols);
    }

    public static Store store;

    public static RoadColumns get(ChunkAccess chunk) {
        return store.get(chunk);
    }

    public static RoadColumns empty() {
        return new RoadColumns(new long[8]);
    }

    public void set(int lx, int lz, boolean open) {
        int i = (lz << 4) | lx;
        bits[i >> 6] |= 1L << (i & 63);
        if (open) bits[4 + (i >> 6)] |= 1L << (i & 63);
    }

    public void unset(int lx, int lz) {
        int i = (lz << 4) | lx;
        bits[i >> 6] &= ~(1L << (i & 63));
        bits[4 + (i >> 6)] &= ~(1L << (i & 63));
    }

    /** Marks (or unmarks) a column of a loaded chunk as road at runtime (house paths). */
    public static void mark(Level level, int x, int z, boolean road) {
        ChunkAccess c = level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (!(c instanceof LevelChunk chunk)) return;
        RoadColumns r = store.get(chunk);
        RoadColumns copy = new RoadColumns(r == null ? new long[8] : Arrays.copyOf(r.bits, 8));
        if (road) copy.set(x & 15, z & 15, true);
        else copy.unset(x & 15, z & 15);
        store.set(chunk, copy);
        chunk.markUnsaved();
    }

    /**
     * A player broke the block a road column is walked on (the block over it has nothing to stand on: air, a plant, a
     * pebble or snow): the road is gone there, so the column stops counting as road (no speed bonus, monsters may
     * spawn). Untouched roads keep every column, their frayed grass and sand edges too. Returns whether it was road.
     */
    public static boolean brokenByPlayer(Level level, net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        if (!isRoad(level, pos.getX(), pos.getZ()) || state.getCollisionShape(level, pos).isEmpty()) return false;
        net.minecraft.core.BlockPos up = pos.above();
        net.minecraft.world.level.block.state.BlockState above = level.getBlockState(up);
        if (!above.getCollisionShape(level, up).isEmpty() && !above.is(net.minecraft.world.level.block.Blocks.SNOW)) return false;
        mark(level, pos.getX(), pos.getZ(), false);
        return true;
    }

    /** Our own writes into loaded chunks (late paint, tree clearing, house paths): they never unmark a column. */
    private static final ThreadLocal<int[]> OWN = ThreadLocal.withInitial(() -> new int[1]);

    public static void own(Runnable writes) {
        int[] d = OWN.get();
        d[0]++;
        try {
            writes.run();
        } finally {
            d[0]--;
        }
    }

    /**
     * A block changed in a loaded chunk by anything (explosion, command, WorldEdit, piston): when the road surface was
     * removed (a solid block gone, nothing solid left in its place or above it) the column stops counting as road, as
     * when a player breaks it. Logs, leaves and mushroom blocks over a road are not its surface.
     */
    public static void changed(net.minecraft.server.level.ServerLevel level, LevelChunk chunk, net.minecraft.core.BlockPos pos,
                               net.minecraft.world.level.block.state.BlockState old, net.minecraft.world.level.block.state.BlockState now) {
        if (OWN.get()[0] > 0 || store == null) return;
        RoadColumns r = store.get(chunk);
        if (r == null || !r.road(pos.getX() & 15, pos.getZ() & 15)) return;
        if (old.getCollisionShape(level, pos).isEmpty() || !now.getCollisionShape(level, pos).isEmpty() || treePart(old)) return;
        net.minecraft.core.BlockPos up = pos.above();
        net.minecraft.world.level.block.state.BlockState above = level.getBlockState(up);
        if (!above.getCollisionShape(level, up).isEmpty() && !above.is(net.minecraft.world.level.block.Blocks.SNOW)) return;
        RoadColumns copy = new RoadColumns(Arrays.copyOf(r.bits, 8));
        copy.unset(pos.getX() & 15, pos.getZ() & 15);
        store.set(chunk, copy);
        chunk.markUnsaved();
    }

    static boolean treePart(net.minecraft.world.level.block.state.BlockState s) {
        return s.is(net.minecraft.tags.BlockTags.LOGS) || s.is(net.minecraft.tags.BlockTags.LEAVES)
            || s.getBlock() instanceof net.minecraft.world.level.block.HugeMushroomBlock;
    }

    public boolean road(int lx, int lz) {
        int i = (lz << 4) | lx;
        return bits.length >= 4 && (bits[i >> 6] & (1L << (i & 63))) != 0;
    }

    public boolean open(int lx, int lz) {
        int i = (lz << 4) | lx;
        return bits.length >= 8 && (bits[4 + (i >> 6)] & (1L << (i & 63))) != 0;
    }

    public boolean any() {
        return Arrays.stream(bits).anyMatch(b -> b != 0);
    }

    /** Always stored, empty too: its presence means "Country Roads has handled this chunk" (old-world retrofit skips it). */
    public static void store(ChunkAccess chunk, RoadColumns cols) {
        store.set(chunk, cols);
        if (!(chunk instanceof LevelChunk) && !(chunk instanceof net.minecraft.world.level.chunk.ImposterProtoChunk)) {
            if (PAINTED.size() > 65_536) PAINTED.clear();
            PAINTED.put(ChunkPos.pack(chunk.getPos().x(), chunk.getPos().z()), cols);
        }
    }

    /**
     * Chunks painted while generating this session, until they load in full. In a big modpack (Craftoria, 2026-11-29)
     * some arrived at the full chunk without the columns stored on the generating chunk: another mod's chunk handling
     * dropped them. They are put back from here instead of the road being painted a second time over itself.
     */
    private static final java.util.concurrent.ConcurrentHashMap<Long, RoadColumns> PAINTED = new java.util.concurrent.ConcurrentHashMap<>();
    public static final java.util.concurrent.atomic.AtomicLong restored = new java.util.concurrent.atomic.AtomicLong();

    /** A full chunk just loaded: its columns, put back if they were lost on the way; null when this session never painted it. */
    public static RoadColumns loaded(LevelChunk chunk) {
        long key = ChunkPos.pack(chunk.getPos().x(), chunk.getPos().z());
        RoadColumns mine = PAINTED.remove(key);
        if (mine == null || store.get(chunk) != null) return null;
        store.set(chunk, mine);
        chunk.markUnsaved();
        if (restored.incrementAndGet() == 1)
            io.github.profetgit.countryroads.CountryRoads.LOG.info("Chunk {} reached the game without the road data Country Roads stored on it while it generated"
                + " (another mod's chunk handling); put back. Further cases are counted, not logged.", chunk.getPos());
        return mine;
    }

    /** The server stopped. */
    public static void forget() {
        PAINTED.clear();
    }

    public static boolean handled(ChunkAccess chunk) {
        return store.get(chunk) != null;
    }

    /** Road column at (x, z) if that chunk is loaded; never loads or generates a chunk. */
    public static RoadColumns at(Level level, int x, int z) {
        ChunkAccess c = level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (!(c instanceof LevelChunk chunk)) return null;
        return store.get(chunk);
    }

    public static boolean isRoad(Level level, int x, int z) {
        RoadColumns r = at(level, x, z);
        return r != null && r.road(x & 15, z & 15);
    }

    public static boolean isOpenRoad(Level level, int x, int z) {
        RoadColumns r = at(level, x, z);
        return r != null && r.open(x & 15, z & 15);
    }
}
