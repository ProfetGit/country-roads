package io.github.profetgit.countryroads.retro;

import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.paint.Canvas;
import io.github.profetgit.countryroads.paint.RoadPainter;
import io.github.profetgit.countryroads.plan.ChunkMask;
import io.github.profetgit.countryroads.plan.RoadNetwork;
import io.github.profetgit.countryroads.world.RoadColumns;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Old worlds: chunks generated before Country Roads was installed get their road the first time they load. Plans
 * are the same seed-fixed plans as for new chunks, so a road continues seamlessly across the old/new border. Chunks
 * players have lived in (or next to), and chunks with crafted blocks near the road, are never touched: the road
 * stops short of them.
 */
public final class Retrofit {
    /** About one hour of a player nearby, in ticks. */
    public static final long LIVED_IN = 72_000;
    private static final long BUDGET_NANOS = 3_000_000;

    /**
     * deferred: a chunk the wait cap let generate before its roads were planned. It is painted as generation would have
     * painted it: players standing around while it waited do not make it lived in, and the village or structure blocks
     * worldgen put there (boxes) are not builds. A block a player placed outside them still keeps the road out.
     */
    private record Job(ServerLevel level, ChunkPos pos, ChunkMask mask, java.util.List<io.github.profetgit.countryroads.world.StreetBands> streets,
                       boolean deferred, java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> boxes) {}

    private static final ConcurrentLinkedQueue<Job> READY = new ConcurrentLinkedQueue<>();
    /** Builds jobs once their road data is ready, never on a planner thread. */
    private static final java.util.concurrent.ExecutorService WAITERS = io.github.profetgit.countryroads.plan.Workers.pool(1, io.github.profetgit.countryroads.plan.Workers.factory("CountryRoads-retrofit"));
    /** Unloaded deferred chunks loaded again to get their roads (chunk key -> server tick of the ticket). */
    private static final java.util.Map<Long, Integer> CATCH_UP = new ConcurrentHashMap<>();
    private static final int CATCH_UP_AT_ONCE = 8, TICKET_TICKS = 400;
    private static final Set<Long> PENDING = ConcurrentHashMap.newKeySet();
    public static final java.util.Map<String, Integer> craftedSeen = new java.util.concurrent.ConcurrentHashMap<>();
    public static long queued, painted, skippedLivedIn, skippedCrafted, plain, streetsPainted, leavesCleared;
    /** Deferred chunks painted that beta.9's rule (lived in, or any crafted block, village houses too) left without their road. */
    public static long deferredRescued;
    /** -Dcountryroads.traceRetro=true: each chunk's generation-time paint (CR-RT gen) and each chunk queued here (CR-RT queue). */
    public static final boolean TRACE = Boolean.getBoolean("countryroads.traceRetro");
    /** Floating pieces of trees too big to fell, removed after a late paint (logs). */
    public static long logsCleared;
    /** Tests only: hold finished jobs until resumed (-Dcountryroads.retrofit.paused=true). */
    public static volatile boolean paused = Boolean.getBoolean("countryroads.retrofit.paused");

    private Retrofit() {}

    /** Bumped when a server stops: jobs of the world before are dropped when they finish. */
    private static volatile int epoch;

    /** The server stopped: nothing queued for its world carries over to the next one opened in the same game. */
    public static void reset() {
        epoch++;
        PARTIAL.clear();
        REVISIT.clear();
        RoadColumns.forget();
        PENDING.clear();
        READY.clear();
        CATCH_UP.clear();
    }

    public static void onLoad(ServerLevel level, LevelChunk chunk, boolean generated) {
        ChunkPos pos = chunk.getPos();
        if (!PARTIAL.isEmpty())
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) {
                    long k = ChunkPos.pack(pos.x() + dx, pos.z() + dz);
                    if ((dx | dz) != 0 && PARTIAL.containsKey(k)) REVISIT.add(k);
                }
        RoadColumns.loaded(chunk);
        // a chunk the wait cap let generate before its roads were planned is painted like an old one, setting or not
        boolean deferred = io.github.profetgit.countryroads.plan.RoadGate.deferred(pos);
        if (deferred) io.github.profetgit.countryroads.plan.RoadGate.finished(pos);
        if (generated && !deferred || RoadColumns.handled(chunk) || !deferred && !io.github.profetgit.countryroads.Config.get().roadsInOldChunks) {
            if (deferred) io.github.profetgit.countryroads.plan.RoadGate.undefer(pos);
            return;
        }
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) return;
        if (!PENDING.add(pos.pack())) return;
        queued++;
        if (TRACE) CountryRoads.LOG.info("CR-RT queue {} generated={} deferred={} on {} chunk={}@{}", pos, generated, deferred, Thread.currentThread().getName(),
            chunk.getClass().getName(), System.identityHashCode(chunk));
        int at = epoch;
        n.masksReady(new long[] {pos.pack()}, RoadNetwork.rankFor(pos.x(), pos.z()))
            .thenApplyAsync(v -> new Job(level, pos, n.mask(pos.x(), pos.z()), n.streets(pos.x(), pos.z()), deferred,
                deferred ? n.worldgenBoxes(pos.x(), pos.z()) : java.util.List.of()), WAITERS)
            .whenComplete((m, err) -> {
                if (at != epoch) return;
                if (err != null) {
                    PENDING.remove(pos.pack());
                    CountryRoads.LOG.error("Road retrofit planning failed for {}", pos, err);
                } else READY.add(m);
            });
    }

    /** Dev checks wait for this: jobs queued, or a loaded deferred chunk the sweep has not queued yet (server thread). */
    public static boolean busy() {
        if (paused) return false;
        if (!PENDING.isEmpty() || !CATCH_UP.isEmpty()) return true;
        var server = io.github.profetgit.countryroads.CountryRoads.server();
        if (server == null) return false;
        for (long k : io.github.profetgit.countryroads.plan.RoadGate.deferredChunks())
            if (io.github.profetgit.countryroads.plan.RoadGate.finished(k)
                || server.overworld().getChunkSource().getChunkNow(ChunkPos.getX(k), ChunkPos.getZ(k)) != null) return true;
        return false;
    }

    /**
     * Every 2 s: a deferred chunk (the wait cap let it generate before its roads were planned) that is loaded but not
     * queued is queued, whatever happened to its load event (it can come before the chunk is marked, or the chunk can
     * unload before its plans are ready and be back since). One that unloaded after it was fully generated (pregeneration)
     * is loaded again a few at a time, so its road does not wait for a player to come by.
     */
    public static void sweep(net.minecraft.server.MinecraftServer server) {
        int now = server.getTickCount();
        // the chunks still waiting for their roads survive a crash (written only when the list changed)
        if (now % 200 == 0) io.github.profetgit.countryroads.plan.RoadGate.save();
        if (paused || now % 10 != 0) return;
        ServerLevel level = server.overworld();
        for (var it = CATCH_UP.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            long k = e.getKey();
            boolean done = !io.github.profetgit.countryroads.plan.RoadGate.deferred(new ChunkPos(ChunkPos.getX(k), ChunkPos.getZ(k)));
            if (!done && now - e.getValue() < TICKET_TICKS) continue;
            io.github.profetgit.countryroads.world.TicketCompat.removeSurvey(level, new ChunkPos(ChunkPos.getX(k), ChunkPos.getZ(k)));
            it.remove();
        }
        if (now % 40 != 0 && CATCH_UP.isEmpty()) return;
        for (long k : io.github.profetgit.countryroads.plan.RoadGate.deferredChunks()) {
            if (PENDING.contains(k)) continue;
            LevelChunk c = level.getChunkSource().getChunkNow(ChunkPos.getX(k), ChunkPos.getZ(k));
            if (c != null) onLoad(level, c, false);
            else if (CATCH_UP.size() < CATCH_UP_AT_ONCE && io.github.profetgit.countryroads.plan.RoadGate.finished(k) && !CATCH_UP.containsKey(k)) {
                io.github.profetgit.countryroads.world.TicketCompat.addSurvey(level, new ChunkPos(ChunkPos.getX(k), ChunkPos.getZ(k)));
                CATCH_UP.put(k, now);
            }
        }
    }

    public static void tick() {
        if (paused) return;
        long until = System.nanoTime() + BUDGET_NANOS;
        if (!REVISIT.isEmpty()) {
            var it = REVISIT.iterator();
            while (it.hasNext() && System.nanoTime() < until) {
                long k = it.next();
                it.remove();
                Partial pa = PARTIAL.get(k);
                if (pa == null) continue;
                int cx = ChunkPos.getX(k), cz = ChunkPos.getZ(k);
                leavesCleared += io.github.profetgit.countryroads.paint.TreeClear.orphanLeaves(pa.level(), cx, cz, pa.minY());
                if (allNear(pa.level(), cx, cz)) PARTIAL.remove(k);
            }
        }
        Job j;
        while (System.nanoTime() < until && (j = READY.poll()) != null) {
            PENDING.remove(j.pos.pack());
            try {
                apply(j);
            } catch (Throwable t) {
                CountryRoads.LOG.error("Road retrofit failed for {}", j.pos, t);
            }
        }
    }

    /** Painted chunks whose leaf cleanup had a neighbour missing: done again once the neighbour loads. */
    private record Partial(ServerLevel level, int minY) {}
    private static final ConcurrentHashMap<Long, Partial> PARTIAL = new ConcurrentHashMap<>();
    private static final Set<Long> REVISIT = ConcurrentHashMap.newKeySet();

    private static boolean allNear(ServerLevel level, int cx, int cz) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (level.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) return false;
        return true;
    }

    private static void apply(Job j) {
        LevelChunk chunk = j.level.getChunkSource().getChunkNow(j.pos.x(), j.pos.z());
        if (chunk == null) return;
        io.github.profetgit.countryroads.plan.RoadGate.undefer(j.pos);
        if (RoadColumns.handled(chunk)) return;
        RoadColumns cols = RoadColumns.empty();
        boolean lived = !j.deferred && livedIn(j.level, j.pos);
        if (!j.mask.any()) plain++;
        else {
            if (lived) skippedLivedIn++;
            // a deferred chunk nobody has been near cannot hold a build: whatever is there is worldgen's, as for the
            // generation-time paint; else structures really there count as worldgen too, predicted or not (also in chunks
            // nobody has been near that are no longer on the deferred list, as after a crash)
            else if (!(j.deferred && chunk.getInhabitedTime() == 0) && crafted(j.level, j.mask, j.boxes)
                && !((j.deferred || chunk.getInhabitedTime() == 0) && !crafted(j.level, j.mask, structurePieces(j.level, j.pos, j.boxes)))) skippedCrafted++;
            else {
                if (j.deferred && (livedIn(j.level, j.pos) || crafted(j.level, j.mask))) deferredRescued++;
                Canvas canvas = Canvas.live(j.level, chunk);
                RoadPainter.paint(canvas, j.mask, cols);
                painted++;
                logsCleared += io.github.profetgit.countryroads.paint.TreeClear.remnants(j.level, canvas.cuts());
                int minY = lowestShaped(j.mask, chunk);
                leavesCleared += io.github.profetgit.countryroads.paint.TreeClear.orphanLeaves(j.level, j.pos.x(), j.pos.z(), minY);
                if (!allNear(j.level, j.pos.x(), j.pos.z())) {
                    if (PARTIAL.size() > 50_000) PARTIAL.clear();
                    PARTIAL.put(j.pos.pack(), new Partial(j.level, minY));
                }
            }
        }
        if (!lived && !j.streets.isEmpty()) streetsPainted += io.github.profetgit.countryroads.paint.StreetPainter.paint(Canvas.live(j.level, chunk), j.streets, j.pos.x(), j.pos.z(), cols);
        RoadColumns.store(chunk, cols);
        chunk.markUnsaved();
    }

    private static java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> structurePieces(ServerLevel level, ChunkPos pos,
            java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> predicted) {
        var out = new java.util.ArrayList<>(predicted);
        //? if >=26.3 {
        var starts = level.structureManager().startsForStructure(pos.x(), pos.z(), s -> true);
        //?} else {
        /*var starts = level.structureManager().startsForStructure(pos, s -> true);
        *///?}
        for (var start : starts)
            for (var piece : start.getPieces()) out.add(piece.getBoundingBox());
        return out;
    }

    /** A little under the lowest ground the painter can have shaped in this chunk. */
    private static int lowestShaped(ChunkMask m, LevelChunk chunk) {
        double low = Double.MAX_VALUE;
        for (int i = 0; i < 256; i++)
            if (m.in[i] >= -io.github.profetgit.countryroads.paint.RoadPainter.CUT_REACH - 0.5f) {
                double s = m.surface(i);
                if (Double.isFinite(s)) low = Math.min(low, s);
            }
        return low == Double.MAX_VALUE ? chunk.getMinY() : Math.max(chunk.getMinY(), (int) Math.floor(low) - 4);
    }

    /** This chunk or a loaded neighbour has had players around for a while. */
    static boolean livedIn(ServerLevel level, ChunkPos pos) {
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                LevelChunk c = level.getChunkSource().getChunkNow(pos.x() + dx, pos.z() + dz);
                if (c != null && c.getInhabitedTime() >= LIVED_IN) return true;
            }
        return false;
    }

    /** Crafted blocks near the road mean someone built here: leave the chunk alone. */
    static boolean crafted(ServerLevel level, ChunkMask m) {
        return crafted(level, m, java.util.List.of());
    }

    /** As above, not counting blocks inside these worldgen piece boxes (2 blocks around them). */
    static boolean crafted(ServerLevel level, ChunkMask m, java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> worldgen) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < 256; i++) {
            // the painter shapes out to CUT_REACH (cut slopes, banks): anything built that far out would be cut
            if (m.in[i] < -io.github.profetgit.countryroads.paint.RoadPainter.CUT_REACH - 0.5f) continue;
            int x = (m.cx << 4) + (i & 15), z = (m.cz << 4) + (i >> 4);
            int top = (int) Math.floor(m.surface(i));
            for (int y = top - 3; y <= top + 10; y++)
                if (isCrafted(level.getBlockState(p.set(x, y, z))) && !inside(worldgen, x, y, z)) {
                    craftedSeen.merge(level.getBlockState(p).getBlock().getDescriptionId().replace("block.minecraft.", ""), 1, Integer::sum);
                    return true;
                }
        }
        return false;
    }

    private static boolean inside(java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> boxes, int x, int y, int z) {
        for (var b : boxes)
            if (x >= b.minX() - 2 && x <= b.maxX() + 2 && y >= b.minY() - 2 && y <= b.maxY() + 2 && z >= b.minZ() - 2 && z <= b.maxZ() + 2) return true;
        return false;
    }

    public static boolean isCrafted(BlockState s) {
        // the roadside field stones' slabs are scenery, not a building (they closed columns to house paths and pushed
        // them away like a wall)
        if (s.is(Blocks.STONE_SLAB) || s.is(Blocks.ANDESITE_SLAB)) return false;
        return s.is(BlockTags.PLANKS) || s.is(BlockTags.WOOL) || s.is(BlockTags.BEDS) || s.is(BlockTags.DOORS) || s.is(Blocks.CHEST)
            || s.is(Blocks.CRAFTING_TABLE) || s.is(Blocks.FURNACE) || s.is(Blocks.TORCH) || s.is(Blocks.WALL_TORCH) || s.is(Blocks.GLASS)
            || s.is(BlockTags.FENCES) || s.is(Blocks.FARMLAND) || s.is(BlockTags.STAIRS) || s.is(BlockTags.SLABS) || s.is(Blocks.COBBLESTONE)
            || s.is(Blocks.STONE_BRICKS) || s.is(BlockTags.SIGNS) || s.is(Blocks.LANTERN)
            || s.is(BlockTags.WALLS) || s.is(BlockTags.FENCE_GATES) || s.is(BlockTags.TRAPDOORS) || s.is(BlockTags.IMPERMEABLE) || s.is(Blocks.BRICKS)
            || s.is(BlockTags.BANNERS) || s.is(BlockTags.CAMPFIRES) || s.is(Blocks.BOOKSHELF) || BUILT.computeIfAbsent(s.getBlock(), Retrofit::builtByName);
    }

    private static final java.util.Map<net.minecraft.world.level.block.Block, Boolean> BUILT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.regex.Pattern BUILT_NAME = java.util.regex.Pattern.compile(
        "concrete|glazed_terracotta|polished_|^smooth_|^cut_|^chiseled_|bricks|tiles|quartz|copper|purpur|_pane|bars|carpet|rail|ladder|chain|lantern|candle"
            + "|^stripped_|barrel|anvil|shulker_box|chest|_table|loom|smoker|stonecutter|grindstone|lectern|composter|cauldron|bell|brewing_stand|beacon"
            + "|jukebox|note_block|hopper|dispenser|dropper|observer|piston|redstone|repeater|comparator|lever|button|pressure_plate|tripwire|daylight"
            + "|target|glowstone|froglight|_bulb|grate|flower_pot|decorated_pot|scaffolding|hay_block|honeycomb_block|_head$|skull|golem_statue"
            + "|^(iron|gold|diamond|emerald|lapis|netherite|coal)_block$");
    /** Natural look-alikes the name rule would catch: badlands terracotta, geode/basalt, ore veins, moss, shelf fungus, our own roadside stones. */
    private static final java.util.regex.Pattern NATURAL_NAME = java.util.regex.Pattern.compile(
        "^raw_|smooth_basalt|moss_carpet|shelf_mushroom|redstone_ore|copper_ore|quartz_ore");

    /** Blocks a player builds with that the tag list above misses (concrete, polished stone, panes, rails, workstations...). */
    private static boolean builtByName(net.minecraft.world.level.block.Block b) {
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath();
        return BUILT_NAME.matcher(id).find() && !NATURAL_NAME.matcher(id).find();
    }
}
