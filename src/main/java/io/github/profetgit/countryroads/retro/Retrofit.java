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
    private static final long BUDGET_NANOS = 3_000_000, BUDGET_IDLE_NANOS = 8_000_000, SWEEP_NANOS = 1_500_000;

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
    private static final int CATCH_UP_MIN = 8, CATCH_UP_MAX = 48, TICKET_TICKS = 200;
    /** Where the last sweep stopped in a long list of waiting chunks. */
    private static int sweepFrom;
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
        NO_VILLAGE.clear();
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
        if (generated) watchVillage(level, chunk);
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

    private static final Set<String> NO_VILLAGE = ConcurrentHashMap.newKeySet();

    /** A village the oracle predicted at this start chunk that the generated chunk does not hold: said once per structure, so a player's log shows which mod or pack changed it. */
    private static void watchVillage(ServerLevel level, LevelChunk chunk) {
        try {
            RoadNetwork n = RoadNetwork.get(level);
            if (n == null) return;
            var v = n.oracle.known(chunk.getPos());
            if (v == null || v.destination()) return;
            var registry = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
            for (var e : chunk.getAllStarts().entrySet()) {
                var key = registry.getKey(e.getKey());
                if (key != null && key.equals(v.structure()) && e.getValue().isValid()) return;
            }
            if (NO_VILLAGE.add(v.structure().toString()))
                CountryRoads.LOG.warn("Country Roads: predicted village {} at {} (chunk {}) did not generate. Another mod or data pack changed structure generation there; roads to such villages end at nothing.",
                    v.structure(), v.pos(), chunk.getPos());
        } catch (Throwable t) {
            // a log line only
        }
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
        long[] waiting = io.github.profetgit.countryroads.plan.RoadGate.deferredChunks();
        if (waiting.length == 0) return;
        // a long backlog loads more chunks at once, and only for plans that are done (a chunk loaded for nothing holds a ticket for nothing)
        int atOnce = Math.min(CATCH_UP_MAX, CATCH_UP_MIN + waiting.length / 16);
        RoadNetwork n = RoadNetwork.get(level);
        long until = System.nanoTime() + SWEEP_NANOS;
        int start = sweepFrom % waiting.length, seen = 0;
        for (; seen < waiting.length; seen++) {
            if ((seen & 31) == 31 && System.nanoTime() > until) break;
            long k = waiting[(start + seen) % waiting.length];
            if (PENDING.contains(k)) continue;
            LevelChunk c = level.getChunkSource().getChunkNow(ChunkPos.getX(k), ChunkPos.getZ(k));
            if (c != null) onLoad(level, c, false);
            else if (CATCH_UP.size() < atOnce && io.github.profetgit.countryroads.plan.RoadGate.finished(k) && !CATCH_UP.containsKey(k)
                && (n == null || n.plansReady(ChunkPos.getX(k), ChunkPos.getZ(k), 60))) {
                io.github.profetgit.countryroads.world.TicketCompat.addSurvey(level, new ChunkPos(ChunkPos.getX(k), ChunkPos.getZ(k)));
                CATCH_UP.put(k, now);
            }
        }
        sweepFrom = start + seen;
    }

    public static void tick(net.minecraft.server.MinecraftServer server) {
        if (paused) return;
        // a tick with time to spare lets more late paints through (the backlog after a pregeneration)
        long last = server.getTickTimesNanos()[(server.getTickCount() + 99) % 100];
        long until = System.nanoTime() + (last < 20_000_000L && !READY.isEmpty() ? BUDGET_IDLE_NANOS : BUDGET_NANOS);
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
            || s.is(BlockTags.FENCES) || s.is(Blocks.FARMLAND) || s.is(BlockTags.STAIRS) || (s.is(BlockTags.SLABS) && !terrainSlab(s)) || s.is(Blocks.COBBLESTONE)
            || s.is(Blocks.STONE_BRICKS) || s.is(BlockTags.SIGNS) || s.is(Blocks.LANTERN)
            || s.is(BlockTags.WALLS) || s.is(BlockTags.FENCE_GATES) || s.is(BlockTags.TRAPDOORS) || s.is(BlockTags.IMPERMEABLE) || s.is(Blocks.BRICKS)
            || s.is(BlockTags.BANNERS) || s.is(BlockTags.CAMPFIRES) || s.is(Blocks.BOOKSHELF) || BUILT.computeIfAbsent(s.getBlock(), Retrofit::builtByName);
    }

    private static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> TERRAIN_SLABS = slabTag("terrain_slabs"), BUILT_SLABS = slabTag("built_slabs");

    private static net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> slabTag(String path) {
        return net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
            net.minecraft.resources.Identifier.fromNamespaceAndPath("countryroads", path));
    }

    /** Dev: -Dcountryroads.noTerrainSlabs=true counts every slab as a build again (the old rule). */
    private static final boolean SLABS_OFF = Boolean.getBoolean("countryroads.noTerrainSlabs");
    private static final java.util.Map<BlockState, Boolean> TERRAIN_SLAB = new java.util.concurrent.ConcurrentHashMap<>();

    /** Tags can change on a data pack reload. */
    public static void forgetTerrainSlabs() {
        TERRAIN_SLAB.clear();
    }

    /**
     * A slab a terrain mod lays on natural ground to smooth hills (Countered's Terrain Slabs): ground, not a build.
     * The tag countryroads:built_slabs says no and countryroads:terrain_slabs says yes; otherwise a slab of another
     * mod (never vanilla: those are builds) whose name minus "_slab" is a natural ground block (grass, dirt, sand,
     * stone...), bottom or double, not waterlogged. Per state, cached.
     */
    public static boolean terrainSlab(BlockState s) {
        if (SLABS_OFF) return false;
        if (!(s.getBlock() instanceof net.minecraft.world.level.block.SlabBlock) && !s.is(BlockTags.SLABS)) return false;
        return TERRAIN_SLAB.computeIfAbsent(s, Retrofit::terrainSlabRule);
    }

    private static boolean terrainSlabRule(BlockState s) {
        if (!(s.getBlock() instanceof net.minecraft.world.level.block.SlabBlock) || s.getValue(net.minecraft.world.level.block.SlabBlock.WATERLOGGED)
            || s.getValue(net.minecraft.world.level.block.SlabBlock.TYPE) == net.minecraft.world.level.block.state.properties.SlabType.TOP) return false;
        if (s.is(BUILT_SLABS)) return false;
        if (s.is(TERRAIN_SLABS)) return true;
        net.minecraft.resources.Identifier id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock());
        if (id.getNamespace().equals("minecraft") || !id.getPath().endsWith("_slab")) return false;
        String name = id.getPath().substring(0, id.getPath().length() - 5);
        for (String ns : new String[]{id.getNamespace(), "minecraft"})
            for (String n : new String[]{name, name + "_block"}) {
                var b = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(net.minecraft.resources.Identifier.fromNamespaceAndPath(ns, n));
                if (b.isPresent() && naturalBase(b.get().defaultBlockState())) return true;
            }
        return false;
    }

    private static boolean naturalBase(BlockState d) {
        return !isCrafted(d) && (d.is(BlockTags.DIRT) || d.is(Blocks.GRASS_BLOCK) || d.is(Blocks.PODZOL) || d.is(Blocks.MUD) || d.is(BlockTags.SAND) || d.is(BlockTags.BASE_STONE_OVERWORLD) || d.is(Blocks.TERRACOTTA) || d.is(Blocks.GRAVEL)
            || d.is(Blocks.CLAY) || d.is(Blocks.SNOW_BLOCK) || d.is(Blocks.SANDSTONE) || d.is(Blocks.RED_SANDSTONE) || d.is(Blocks.NETHERRACK) || d.is(Blocks.MYCELIUM));
    }

    /** The top block of a column is a bottom terrain slab on natural ground: the ground is the block under it, the slab a cover like a plant. */
    public static boolean slabCover(BlockState top, BlockState below) {
        return terrainSlab(top) && top.getValue(net.minecraft.world.level.block.SlabBlock.TYPE) == net.minecraft.world.level.block.state.properties.SlabType.BOTTOM
            && !isCrafted(below) && !below.is(BlockTags.LOGS) && below.getFluidState().isEmpty();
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
