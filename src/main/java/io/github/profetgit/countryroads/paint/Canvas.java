package io.github.profetgit.countryroads.paint;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.server.level.ServerLevel;

/** Where the painter writes: a chunk still generating (no updates at all), or a live chunk in a running level. */
public interface Canvas {
    BlockState get(BlockPos pos);

    void set(BlockPos pos, BlockState state);

    /** Exactly this state: no connection updates for it or its neighbours (posts that must not latch onto terrain). */
    void setExact(BlockPos pos, BlockState state);

    /** A block entity for the block just set at its position (signs). */
    void blockEntity(BlockEntity be);

    Holder<Biome> biome(int x, int y, int z);

    int minY();

    /** First free y of the world surface heightmap at this column (the top solid block is one below). */
    int surface(int x, int z);

    int maxY();

    /** The level entities are made for (null when unknown: entities are then skipped). */
    default ServerLevel level() {
        return null;
    }

    /** An entity standing in the chunk: stored with it while it generates, added to the level on a live chunk. */
    default void addEntity(net.minecraft.world.entity.Entity entity) {
    }

    /** Called before a log in the road's way is removed: a live canvas fells the whole tree. */
    default void beforeRemovingLog(BlockPos pos) {
    }

    /** A live canvas: the cuts through trees too big to fell (for {@link TreeClear#remnants}); null otherwise. */
    default TreeClear.Cuts cuts() {
        return null;
    }

    static Canvas proto(ChunkAccess chunk) {
        return new Canvas() {
            public BlockState get(BlockPos pos) {
                return chunk.getBlockState(pos);
            }

            public void set(BlockPos pos, BlockState state) {
                if (PaintRules.keepsRail(this, pos, state)) return;
                if (io.github.profetgit.countryroads.gen.GenContext.debug(pos.getX(), pos.getZ()))
                    io.github.profetgit.countryroads.gen.GenContext.trace("paint " + pos.toShortString() + " " + chunk.getBlockState(pos) + " -> " + state);
                chunk.setBlockState(pos, state, 0);
                // fences, walls, stairs and the like get their connections when the chunk is finished
                if (PaintRules.connects(state)) chunk.markPosForPostProcessing(pos);
            }

            public void setExact(BlockPos pos, BlockState state) {
                if (PaintRules.keepsRail(this, pos, state)) return;
                if (io.github.profetgit.countryroads.gen.GenContext.debug(pos.getX(), pos.getZ()))
                    io.github.profetgit.countryroads.gen.GenContext.trace("paint " + pos.toShortString() + " " + chunk.getBlockState(pos) + " -> " + state);
                chunk.setBlockState(pos, state, 0);
            }

            public void blockEntity(BlockEntity be) {
                chunk.setBlockEntity(be);
            }

            public Holder<Biome> biome(int x, int y, int z) {
                //? if >=26.4 {
                /*return chunk.getBiome(x, y, z);
                *///?} else {
                return chunk.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z));
                //?}
            }

            public int minY() {
                return chunk.getMinY();
            }

            public int surface(int x, int z) {
                return chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, x & 15, z & 15);
            }

            public int maxY() {
                return chunk.getMaxY();
            }

            public ServerLevel level() {
                return io.github.profetgit.countryroads.gen.GenContext.level();
            }

            public void addEntity(net.minecraft.world.entity.Entity entity) {
                chunk.addEntity(entity);
            }
        };
    }

    static Canvas live(ServerLevel level, LevelChunk chunk) {
        return new Canvas() {
            public BlockState get(BlockPos pos) {
                return level.getBlockState(pos);
            }

            public void set(BlockPos pos, BlockState state) {
                if (PaintRules.keepsRail(this, pos, state)) return;
                // clients see it and connecting blocks shape themselves; no neighbour physics (no falling sand, no drops)
                io.github.profetgit.countryroads.world.RoadColumns.own(() -> level.setBlock(pos, state, Block.UPDATE_CLIENTS | (PaintRules.connects(state) ? Block.UPDATE_NEIGHBORS : Block.UPDATE_KNOWN_SHAPE)));
            }

            public void setExact(BlockPos pos, BlockState state) {
                if (PaintRules.keepsRail(this, pos, state)) return;
                io.github.profetgit.countryroads.world.RoadColumns.own(() -> level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE));
            }

            public void blockEntity(BlockEntity be) {
                level.setBlockEntity(be);
            }

            public Holder<Biome> biome(int x, int y, int z) {
                //? if >=26.4 {
                /*return level.getBiome(x, y, z);
                *///?} else {
                return level.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z));
                //?}
            }

            public int minY() {
                return level.getMinY();
            }

            public int surface(int x, int z) {
                return level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z);
            }

            public int maxY() {
                return level.getMaxY();
            }

            private final TreeClear.Cuts cuts = new TreeClear.Cuts();

            public void beforeRemovingLog(BlockPos pos) {
                TreeClear.fell(level, pos, cuts);
            }

            public TreeClear.Cuts cuts() {
                return cuts;
            }

            public ServerLevel level() {
                return level;
            }

            public void addEntity(net.minecraft.world.entity.Entity entity) {
                level.addFreshEntity(entity);
            }
        };
    }
}
