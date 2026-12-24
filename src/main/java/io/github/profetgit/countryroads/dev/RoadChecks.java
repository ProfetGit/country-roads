package io.github.profetgit.countryroads.dev;

import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.plan.ChunkMask;
import io.github.profetgit.countryroads.plan.Edge;
import io.github.profetgit.countryroads.plan.EdgePlan;
import io.github.profetgit.countryroads.plan.RoadNetwork;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Dev checks for the worldgen roads: pregenerate, verify the painted surface against the plan, hash, list roads. */
final class RoadChecks {
    private RoadChecks() {}

    /**
     * A player digs up the top block of the nearest road column (within 48): that column must stop
     * counting as road (speed, spawn rule), the one beside it not. Calls the rule PathBlocks.beforeBreak (every loader's
     * break event) runs for a player, without a fake player (they differ per loader).
     */
    public static int digtest(CommandSourceStack src) {
        net.minecraft.server.level.ServerLevel level = src.getLevel();
        BlockPos at = BlockPos.containing(src.getPosition());
        // a dev command: the few chunks around are loaded (generated) here, on the server thread
        for (int cx = (at.getX() - 48) >> 4; cx <= (at.getX() + 49) >> 4; cx++)
            for (int cz = (at.getZ() - 48) >> 4; cz <= (at.getZ() + 48) >> 4; cz++) level.getChunk(cx, cz);
        for (int r = 0; r <= 48; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = at.getX() + dx, z = at.getZ() + dz;
                    if (!io.github.profetgit.countryroads.world.RoadColumns.isRoad(level, x, z) || !io.github.profetgit.countryroads.world.RoadColumns.isRoad(level, x + 1, z)) continue;
                    BlockPos top = new BlockPos(x, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1, z);
                    var state = level.getBlockState(top);
                    if (state.getCollisionShape(level, top).isEmpty()) continue;
                    io.github.profetgit.countryroads.world.RoadColumns.brokenByPlayer(level, top, state);
                    level.destroyBlock(top, false);
                    boolean after = io.github.profetgit.countryroads.world.RoadColumns.isRoad(level, x, z), beside = io.github.profetgit.countryroads.world.RoadColumns.isRoad(level, x + 1, z);
                    report(src, "CR-DIG " + (!after && beside ? "PASS" : "FAIL") + " at " + x + "," + top.getY() + "," + z + " block=" + state.getBlock().getDescriptionId()
                        + " roadAfter=" + after + " besideStillRoad=" + beside);
                    return 1;
                }
        report(src, "CR-DIG FAIL no road column within 48 blocks");
        return 1;
    }

    private static void report(CommandSourceStack src, String line) {
        CountryRoads.LOG.info(line);
        src.sendSuccess(() -> Component.literal(line), false);
    }

    private static int[] area(CommandSourceStack src, int radius) {
        BlockPos at = BlockPos.containing(src.getPosition());
        int r = radius >> 4;
        return new int[]{(at.getX() >> 4) - r, (at.getZ() >> 4) - r, 2 * r + 1};
    }

    /** Generates every chunk in the square to FULL, a time budget per tick. */
    static int pregen(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        int[] a = area(src, radius);
        int total = a[2] * a[2];
        int[] next = {0};
        long[] worst = {0};
        long t0 = System.nanoTime();
        RoadNetwork n = RoadNetwork.get(level);
        DevCommands.queue(() -> {
            long start = System.nanoTime(), until = start + 45_000_000L;
            while (next[0] < total && System.nanoTime() < until) {
                int i = next[0]++;
                level.getChunkSource().getChunk(a[0] + i % a[2], a[1] + i / a[2], ChunkStatus.FULL, true);
            }
            worst[0] = Math.max(worst[0], System.nanoTime() - start);
            if (next[0] < total) return false;
            report(src, String.format("CR-PREGEN chunks=%d s=%.1f worstSliceMs=%.0f routed=%d failed=%d routeMs=%d genWaitMs=%d",
                total, (System.nanoTime() - t0) / 1e9, worst[0] / 1e6, n == null ? 0 : n.routed.get(), n == null ? 0 : n.failed.get(),
                n == null ? 0 : n.routeNanos.get() / 1_000_000, n == null ? 0 : n.waitNanos.get() / 1_000_000));
            return true;
        });
        return 1;
    }

    private static boolean streamGap(ChunkAccess chunk, ServerLevel level, BlockPos.MutableBlockPos pos, int x, int top, int z) {
        boolean wet = false;
        for (int y = top; y >= top - 3 && !wet; y--) wet = !chunk.getBlockState(pos.set(x, y, z)).getFluidState().isEmpty();
        if (!wet) return false;
        return bridgeNear(level, pos, x, top, z);
    }

    /** A stream bridge's planks within 4 columns and a block of this height. */
    static boolean bridgeNear(net.minecraft.world.level.LevelReader level, BlockPos.MutableBlockPos pos, int x, int top, int z) {
        for (int dx = -4; dx <= 4; dx++)
            for (int dz = -4; dz <= 4; dz++)
                for (int y = top - 1; y <= top + 1; y++)
                    if (level.getBlockState(pos.set(x + dx, y, z + dz)).is(BlockTags.PLANKS)) return true;
        return false;
    }

    /** A walkway piece within 3 columns and a block of y (RoadPainter.walkway). */
    static boolean walkwayNear(net.minecraft.world.level.LevelReader level, BlockPos.MutableBlockPos pos, int x, int y, int z) {
        for (int dx = -3; dx <= 3; dx++)
            for (int dz = -3; dz <= 3; dz++)
                for (int yy = y - 1; yy <= y + 1; yy++)
                    if (walkwayPiece(level.getBlockState(pos.set(x + dx, yy, z + dz)))) return true;
        return false;
    }

    static boolean walkwayPiece(BlockState s) {
        return s.is(Blocks.SPRUCE_SLAB) || s.is(Blocks.SPRUCE_TRAPDOOR) || s.is(Blocks.CAMPFIRE);
    }

    private static boolean isSurface(BlockState s) {
        return s.is(Blocks.DIRT_PATH) || io.github.profetgit.countryroads.paint.PaintRules.solid(s);
    }

    /** Every painted column must carry the planned surface; adjacent road columns must not jump more than a block. */
    static int check(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) {
            report(src, "CR-CHECK FAIL no road network in this level");
            return 0;
        }
        int[] a = area(src, radius);
        int total = a[2] * a[2];
        int[] next = {0};
        long[] cols = {0}, bad = {0}, breaks = {0}, steps = {0}, skipped = {0}, floating = {0}, snowyBare = {0}, lanternPairs = {0}, railsInRoad = {0};
        Set<String> examples = new LinkedHashSet<>();
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        TreeCheck trees = new TreeCheck(level, examples);
        DevCommands.queue(() -> {
            long until = System.nanoTime() + 45_000_000L;
            while (next[0] < total && System.nanoTime() < until) {
                int i = next[0]++;
                int cx = a[0] + i % a[2], cz = a[1] + i / a[2];
                ChunkMask m = n.mask(cx, cz);
                if (!m.any()) continue;
                ChunkAccess chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, true);
                var saved = io.github.profetgit.countryroads.world.RoadColumns.get(chunk);
                boolean hasRoad = false;
                for (float v : m.in) hasRoad |= v >= 0;
                if (saved != null && !saved.any() && hasRoad) {
                    // deliberately left alone (old-world chunk players live in)
                    skipped[0]++;
                    continue;
                }
                for (int c = 0; c < 256; c++) {
                    if (m.in[c] < -5 || m.in[c] == Float.NEGATIVE_INFINITY) continue;
                    int fx = (cx << 4) + (c & 15), fz = (cz << 4) + (c >> 4), ft = (int) Math.floor(m.surface(c));
                    for (int y = ft - 3; y <= ft + 14; y++) {
                        BlockState st = chunk.getBlockState(pos.set(fx, y, fz));
                        if (st.isAir()) continue;
                        if (st.is(BlockTags.RAILS)) railsInRoad[0]++;
                        if (st.is(Blocks.LANTERN)) {
                            // two lanterns side by side (any of the 26 neighbours) are never wanted
                            boolean pair = false;
                            for (int dx = -1; dx <= 1 && !pair; dx++)
                                for (int dz = -1; dz <= 1 && !pair; dz++)
                                    for (int dy = -1; dy <= 1 && !pair; dy++)
                                        pair = (dx | dy | dz) != 0 && level.getBlockState(pos.set(fx + dx, y + dy, fz + dz)).is(Blocks.LANTERN);
                            if (pair) {
                                lanternPairs[0]++;
                                if (examples.size() < 6) examples.add("lanternPair " + fx + "," + y + "," + fz);
                            }
                        }
                        BlockState below = chunk.getBlockState(pos.set(fx, y - 1, fz));
                        boolean plant = st.canBeReplaced() && st.getFluidState().isEmpty() && !st.is(Blocks.SNOW) && !st.is(BlockTags.LEAVES) && !st.is(Blocks.VINE) && !st.is(BlockTags.CAVE_VINES) && !st.is(Blocks.HANGING_ROOTS);
                        if (plant && below.isAir()) {
                            floating[0]++;
                            if (examples.size() < 6) examples.add("floating " + fx + "," + y + "," + fz + "=" + st.getBlock().getDescriptionId());
                        }
                        if (st.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY)
                            && st.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY)) {
                            BlockState up = chunk.getBlockState(pos.set(fx, y + 1, fz));
                            if (up.isAir()) {
                                snowyBare[0]++;
                                io.github.profetgit.countryroads.CountryRoads.LOG.info("CR-ITEM frosty " + fx + "," + y + "," + fz + " in=" + m.in[c] + " top=" + ft + " " + st);
                                if (examples.size() < 6) examples.add("frosty " + fx + "," + y + "," + fz);
                            }
                        }
                    }
                }
                trees.chunk(m, cx, cz, io.github.profetgit.countryroads.paint.RoadPainter.BANK_REACH);
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int c = ChunkMask.idx(lx, lz);
                        if (m.in[c] < 0) continue;
                        double q = m.surface(c);
                        int top = (int) Math.floor(q);
                        boolean half = q - top >= 0.5;
                        int x = (cx << 4) + lx, z = (cz << 4) + lz;
                        cols[0]++;
                        if (m.conn[c]) {
                            sha.update(chunk.getBlockState(pos.set(x, top, z)).toString().getBytes());
                            continue;
                        }
                        BlockState surf = chunk.getBlockState(pos.set(x, top, z));
                        BlockState above = chunk.getBlockState(pos.set(x, top + 1, z));
                        boolean ok = isSurface(surf) && (above.getBlock() instanceof SlabBlock || above.isAir() || above.is(Blocks.STONE_BUTTON))
                            && chunk.getBlockState(pos.set(x, top + 2, z)).isAir();
                        // road-design spike (2026-11-18): TRACK's centre-strip grass tuft
                        if (!ok && surf.is(Blocks.GRASS_BLOCK) && above.is(Blocks.SHORT_GRASS) && chunk.getBlockState(pos.set(x, top + 2, z)).isAir()) ok = true;
                        // a ford through another mod's stream (RoadPainter.streamCrossing): its water on the road, a bed under it
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && !surf.getFluidState().isEmpty() && above.isAir()
                            && isSurface(chunk.getBlockState(pos.set(x, top - 1, z)))) ok = true;
                        // beside a crossing laid square on a diagonal road (RoadPainter.square) the road's own columns keep the
                        // stream open: air or water on the road over stream water, the bridge's planks within 4
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && (surf.isAir() || !surf.getFluidState().isEmpty())
                            && streamGap(chunk, level, pos, x, top, z)) ok = true;
                        // a long ford or a crossing near a boardwalk: the boardwalk's walkway pieces on the stream's water or on
                        // the road block, a block over the road (RoadPainter.walkway)
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && walkwayPiece(above)
                            && (!surf.getFluidState().isEmpty() || isSurface(surf)) && chunk.getBlockState(pos.set(x, top + 2, z)).isAir()) ok = true;
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && walkwayPiece(surf) && above.isAir()) ok = true;
                        // ...or laid a block under this column's planned top (a dry row of a walkway, cut down to its layer)
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && surf.isAir() && above.isAir()
                            && walkwayPiece(chunk.getBlockState(pos.set(x, top - 1, z)))) ok = true;
                        // ...or a squared crossing's landing easing from the deck to the road, a block under this column's planned top
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && surf.isAir() && above.isAir()
                            && isSurface(chunk.getBlockState(pos.set(x, top - 1, z))) && bridgeNear(level, pos, x, top - 1, z)) ok = true;
                        // ...or the road climbing from a walkway to the bank half a block a row, a block under its planned top
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && surf.isAir() && above.isAir()
                            && isSurface(chunk.getBlockState(pos.set(x, top - 1, z))) && walkwayNear(level, pos, x, top - 1, z)) ok = true;
                        // a squared crossing's row takes the highest planned surface of its columns (RoadPainter.squareBridge): its
                        // deck, rail or post can stand a block over this column's own planned top
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON
                            && (above.is(BlockTags.PLANKS) || above.is(BlockTags.WOODEN_SLABS) || above.is(BlockTags.LOGS))
                            && bridgeNear(level, pos, x, top + 1, z)) ok = true;
                        // ...and its landing on the axis past a deck end: road at the deck end's height
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && isSurface(above) && isSurface(surf)
                            && (chunk.getBlockState(pos.set(x, top + 2, z)).isAir() || chunk.getBlockState(pos).getBlock() instanceof SlabBlock)
                            && bridgeNear(level, pos, x, top + 1, z)) ok = true;
                        // ...and a road column on that bridge's rail line carries its stringer and fence or post
                        if (!ok && io.github.profetgit.countryroads.compat.StreamsReflowing.ON && surf.is(BlockTags.LOGS)
                            && (above.is(BlockTags.FENCES) || above.is(BlockTags.LOGS)) && bridgeNear(level, pos, x, top, z)) ok = true;
                        // another mod's railway the painter left alone: a level crossing
                        if (!ok && (surf.is(BlockTags.RAILS) || above.is(BlockTags.RAILS) || chunk.getBlockState(pos.set(x, top - 1, z)).is(BlockTags.RAILS))) ok = true;
                        if (!ok) {
                            bad[0]++;
                            if (examples.size() < 6) examples.add(x + "," + top + "," + z + "=" + surf.getBlock().getDescriptionId() + "/" + above.getBlock().getDescriptionId());
                        }
                        for (int k = top - 1; k <= top + 3; k++)
                            sha.update(chunk.getBlockState(pos.set(x, k, z)).toString().getBytes());
                        if (lx < 15) breaks(m, c, ChunkMask.idx(lx + 1, lz), breaks, steps);
                        else {
                            ChunkMask e = n.mask(cx + 1, cz);
                            breaks(m, c, e, ChunkMask.idx(0, lz), breaks, steps);
                        }
                        if (lz < 15) breaks(m, c, ChunkMask.idx(lx, lz + 1), breaks, steps);
                        else {
                            ChunkMask s = n.mask(cx, cz + 1);
                            breaks(m, c, s, ChunkMask.idx(lx, 0), breaks, steps);
                        }
                    }
                }
            }
            if (next[0] < total) return false;
            long[] be = bridgeEnds(level, n, a);
            String verdict = cols[0] > 0 && bad[0] == 0 && be[1] == 0 && breaks[0] == 0 && floating[0] == 0 && snowyBare[0] == 0 && lanternPairs[0] == 0
                && trees.floatingTrees == 0 && trees.floatingMushrooms == 0 && trees.floatingLeaves == 0 && trees.floatingBamboo == 0 && trees.overhangs == 0 ? "PASS" : "FAIL";
            report(src, "CR-CHECK " + verdict + " roadColumns=" + cols[0] + " bad=" + bad[0] + " breaks=" + breaks[0] + " oneBlockSteps=" + steps[0] + " skippedChunks=" + skipped[0] + " floatingPlants=" + floating[0] + " frostyBareGrass=" + snowyBare[0] + " lanternPairs=" + lanternPairs[0]
                + " bridgeEnds=" + be[0] + " bridgeEndBlocked=" + be[1] + " bridgeEndGap=" + be[2] + " railsInRoad=" + railsInRoad[0] + " railWritesKept=" + io.github.profetgit.countryroads.paint.PaintRules.RAIL_SKIPS.get() + " railColumnsKept=" + io.github.profetgit.countryroads.paint.PaintRules.railColumns()
                + " treesUndone=" + io.github.profetgit.countryroads.gen.GenContext.UNDONE.get() + " floatingTrees=" + trees.floatingTrees + " floatingMushrooms=" + trees.floatingMushrooms + " floatingLeaves=" + trees.floatingLeaves + " floatingBamboo=" + trees.floatingBamboo + " (vanilla loose leaves " + trees.vanillaLeaves + ") overhangs=" + trees.overhangs + " (structure lips " + trees.vanillaLips + ")"
                + " examples=" + examples);
            String grassed = io.github.profetgit.countryroads.paint.PaintRules.grassed();
            if (grassed != null) report(src, grassed);
            report(src, "CR-HASH " + HexFormat.of().formatHex(sha.digest()).substring(0, 16) + " columns=" + cols[0]);
            return true;
        });
        return 1;
    }

    /**
     * Every bridge/boardwalk end in the area: the 10 road samples before a deck and the first 3 on it must have no log,
     * leaf or mushroom block in the walking space (surface +1..+2) and the road block under them (blocked), nor air
     * where the road surface should be (gap). Returns {ends, blocked, gap}; every hit logs a CR-ITEM bridgeEnd line.
     */
    static long[] bridgeEnds(ServerLevel level, RoadNetwork n, int[] a) {
        long[] r = new long[3];
        int x0 = a[0] << 4, z0 = a[1] << 4, x1 = (a[0] + a[2]) << 4, z1 = (a[1] + a[2]) << 4;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (EdgePlan p : n.readyPlans()) {
            int len = p.length();
            for (int i = 1; i < len; i++) {
                boolean deckA = p.kind[i - 1] == EdgePlan.BRIDGE || p.kind[i - 1] == EdgePlan.BOARDWALK;
                boolean deckB = p.kind[i] == EdgePlan.BRIDGE || p.kind[i] == EdgePlan.BOARDWALK;
                if (deckA == deckB) continue;
                int dir = deckB ? -1 : 1;
                int deck = deckB ? i : i - 1;
                if (p.x[deck] < x0 + 8 || p.x[deck] > x1 - 8 || p.z[deck] < z0 + 8 || p.z[deck] > z1 - 8) continue;
                r[0]++;
                boolean hitB = false, hitG = false;
                for (int k = -2; k <= 10 && !(hitB && hitG); k++) {
                    int j = deck + dir * k;
                    if (j < 0 || j >= len) continue;
                    boolean onDeck = k <= 0;
                    if (onDeck != (p.kind[j] == EdgePlan.BRIDGE || p.kind[j] == EdgePlan.BOARDWALK)) continue;
                    if (!onDeck && (p.kind[j] == EdgePlan.TUNNEL)) continue;
                    double tx = p.x[Math.min(len - 1, j + 1)] - p.x[Math.max(0, j - 1)], tz = p.z[Math.min(len - 1, j + 1)] - p.z[Math.max(0, j - 1)];
                    double tl = Math.hypot(tx, tz);
                    if (tl == 0) continue;
                    double nx = -tz / tl, nz = tx / tl;
                    int y = Math.round(p.y[j]);
                    for (int s = onDeck ? 0 : -1; s <= (onDeck ? 0 : 1); s++) {
                        int bx = (int) Math.floor(p.x[j] + nx * s), bz = (int) Math.floor(p.z[j] + nz * s);
                        if (level.getChunkSource().getChunkNow(bx >> 4, bz >> 4) == null) continue;
                        for (int dy = 1; dy <= 2; dy++) {
                            BlockState st = level.getBlockState(pos.set(bx, y + dy, bz));
                            if (st.is(BlockTags.LEAVES) || (st.is(BlockTags.LOGS) && s == 0)
                                || st.is(Blocks.RED_MUSHROOM_BLOCK) || st.is(Blocks.BROWN_MUSHROOM_BLOCK)) {
                                if (!hitB) r[1]++;
                                hitB = true;
                                CountryRoads.LOG.info("CR-ITEM bridgeEnd blocked " + bx + "," + (y + dy) + "," + bz + " " + st.getBlock().getDescriptionId()
                                    + " plan=" + name(p) + " sample=" + j + " deckAt=" + deck + " " + (onDeck ? "deck" : "approach" + k) + " roadY=" + y);
                            }
                        }
                        if (s == 0 && !onDeck) {
                            boolean solid = false;
                            for (int dy = -1; dy <= 0; dy++) solid |= isSurface(level.getBlockState(pos.set(bx, y + dy, bz)));
                            if (!solid) {
                                if (!hitG) r[2]++;
                                hitG = true;
                                CountryRoads.LOG.info("CR-ITEM bridgeEnd gap " + bx + "," + y + "," + bz + " " + level.getBlockState(pos.set(bx, y, bz)).getBlock().getDescriptionId()
                                    + " plan=" + name(p) + " sample=" + j + " approach" + k + " roadY=" + y);
                            }
                        }
                    }
                }
            }
        }
        return r;
    }

    private static String name(io.github.profetgit.countryroads.plan.EdgePlan p) {
        return p == null ? "?" : p.edge.a().pos().toShortString() + "->" + p.edge.b().pos().toShortString() + "#" + System.identityHashCode(p);
    }

    private static void breaks(ChunkMask m, int c, int c2, long[] breaks, long[] steps) {
        breaks(m, c, m, c2, breaks, steps);
    }

    private static void breaks(ChunkMask m, int c, ChunkMask m2, int c2, long[] breaks, long[] steps) {
        if (m2.in[c2] < 0 || m.conn[c] || m2.conn[c2]) return;
        double d = Math.abs(m.surface(c) - m2.surface(c2));
        if (d > 1) {
            breaks[0]++;
            CountryRoads.LOG.info("CR-BREAK chunk " + m.cx + "," + m.cz + " col " + (c & 15) + "," + (c >> 4) + " " + m.surface(c) + " vs " + m2.surface(c2)
                + " kinds " + m.kind[c] + "/" + m2.kind[c2] + " s " + m.s[c] + "/" + m2.s[c2]
                + " roads " + name(m.plan[c]) + " / " + name(m2.plan[c2]));
            if (Boolean.getBoolean("countryroads.dumpBreaks") && m.plan[c] != null) {
                var p = m.plan[c];
                StringBuilder sb = new StringBuilder("CR-BREAKPLAN len=" + p.length() + " connA=" + p.connA + " connB=" + p.connB + " :");
                for (int k = Math.max(0, (int) m.s[c] - 8); k <= Math.min(p.length() - 1, (int) m.s[c] + 8); k++)
                    sb.append(' ').append(k).append('@').append((int) p.x[k]).append(',').append((int) p.z[k]).append('/').append(p.y[k]).append('k').append(p.kind[k])
                        .append(p.shared != null && p.shared[k] ? "S" : "");
                CountryRoads.LOG.info(sb.toString());
            }
        } else if (d == 1) steps[0]++;
    }

    /**
     * Camera positions along roads in the area: the steepest stretch, a causeway if any, the curviest and a plain
     * one, each from the roadside, plus an overhead view. Lines: CR-SHOT x y z yaw pitch label.
     */
    static int shots(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) return 0;
        BlockPos at = BlockPos.containing(src.getPosition());
        List<EdgePlan> plans = new ArrayList<>();
        for (EdgePlan p : n.readyPlans()) {
            for (int i = 0; i < p.length(); i += 8)
                if (Math.abs(p.x[i] - at.getX()) <= radius && Math.abs(p.z[i] - at.getZ()) <= radius) {
                    plans.add(p);
                    break;
                }
        }
        if (plans.isEmpty()) {
            report(src, "CR-SHOT none");
            return 0;
        }
        // best sample per label: steep, curve, plain, and the middle of the longest run of each structure kind
        String[] labels = {"steep", "curve", "plain", "bridge", "boardwalk", "tunnel"};
        double[] best = new double[labels.length];
        java.util.Arrays.fill(best, -1);
        int[][] pick = new int[labels.length][];
        for (int pi = 0; pi < plans.size(); pi++) {
            EdgePlan p = plans.get(pi);
            for (int i = 20; i + 20 < p.length(); i += 3) {
                if (Math.abs(p.x[i] - at.getX()) > radius || Math.abs(p.z[i] - at.getZ()) > radius) continue;
                double slope = Math.abs(p.y[i + 10] - p.y[i - 10]);
                double turn = Math.abs(Math.atan2(p.z[i + 15] - p.z[i], p.x[i + 15] - p.x[i]) - Math.atan2(p.z[i] - p.z[i - 15], p.x[i] - p.x[i - 15]));
                if (turn > Math.PI) turn = 2 * Math.PI - turn;
                boolean ground = p.kind[i] == EdgePlan.GROUND;
                double run = p.runPos[i] + p.runLen[i] * 0.01;
                double[] score = {ground ? slope : -1, ground ? turn : -1, ground ? 1 / (1 + slope + turn) : -1,
                    p.kind[i] == EdgePlan.BRIDGE ? run : -1, p.kind[i] == EdgePlan.BOARDWALK ? run : -1, p.kind[i] == EdgePlan.TUNNEL ? run : -1};
                for (int k = 0; k < labels.length; k++)
                    if (score[k] > best[k]) {
                        best[k] = score[k];
                        pick[k] = new int[]{pi, i};
                    }
            }
        }
        for (int k = 0; k < labels.length; k++) {
            if (pick[k] == null || best[k] < 0) continue;
            EdgePlan p = plans.get(pick[k][0]);
            int i = pick[k][1];
            float tx = (float) (p.x[i + 6] - p.x[i - 6]), tz = (float) (p.z[i + 6] - p.z[i - 6]);
            float len = (float) Math.hypot(tx, tz);
            tx /= len;
            tz /= len;
            double back = k == 5 ? 22 : 13, side = k >= 3 ? 14 : 7, up = k == 5 ? 3 : k >= 3 ? 6 : 5;
            double cx = p.x[i] - tx * back - tz * side, cz = p.z[i] - tz * back + tx * side, cy = p.y[i] + up;
            if (k == 5) {
                // look into the tunnel mouth from outside, straight along the road
                int j = Math.max(0, i - p.runPos[i] - 1);
                cx = p.x[j] - tx * 12;
                cz = p.z[j] - tz * 12;
                cy = p.y[j] + 3;
                shot(src, cx, cy, cz, p.x[j], p.y[j] + 2, p.z[j], labels[k]);
                continue;
            }
            shot(src, cx, cy, cz, p.x[i] + tx * 4, p.y[i], p.z[i] + tz * 4, labels[k]);
            if (k == 2) {
                EdgePlan.Decor sign = null, lamp = null;
                EdgePlan camp = null;
                for (EdgePlan q : plans) {
                    for (EdgePlan.Decor d : q.decor) {
                        if (Math.abs(d.x() - at.getX()) > radius || Math.abs(d.z() - at.getZ()) > radius) continue;
                        if (d.type() == EdgePlan.SIGN && sign == null) sign = d;
                        if (d.type() == EdgePlan.LAMP && lamp == null) lamp = d;
                    }
                    if (q.campChunk != 0 && camp == null) camp = q;
                }
                if (sign != null) {
                    double fx = sign.toRoad().getStepX(), fz = sign.toRoad().getStepZ(), ax = sign.along().getStepX(), az = sign.along().getStepZ();
                    shot(src, sign.x() + 0.5 + fx * 5 - ax * 2.5, sign.y() + 3.2, sign.z() + 0.5 + fz * 5 - az * 2.5, sign.x() + 0.5, sign.y() + 3, sign.z() + 0.5, "sign");
                }
                EdgePlan.Decor junction = null;
                for (EdgePlan q : plans)
                    for (EdgePlan.Decor d : q.decor)
                        if (junction == null && d.back().contains("\n") && Math.abs(d.x() - at.getX()) <= radius && Math.abs(d.z() - at.getZ()) <= radius) junction = d;
                if (junction != null)
                    shot(src, junction.x() - 14.5, junction.y() + 22, junction.z() - 14.5, junction.x() + 4, junction.y(), junction.z() + 4, "junction");
                for (EdgePlan q : plans) {
                    if (Math.abs(q.x[0] - at.getX()) > radius || Math.abs(q.z[0] - at.getZ()) > radius || q.length() < 40) continue;
                    float ux = (float) (q.x[0] - q.x[30]), uz = (float) (q.z[0] - q.z[30]);
                    float ul = (float) Math.hypot(ux, uz);
                    shot(src, q.x[30] - ux / ul * 6 + 3, q.y[30] + 10, q.z[30] - uz / ul * 6 + 3, q.x[0], q.y[0] + 1, q.z[0], "villagejoin");
                    break;
                }
                if (lamp != null) {
                    double fx = lamp.toRoad().getStepX(), fz = lamp.toRoad().getStepZ(), ax = lamp.along().getStepX(), az = lamp.along().getStepZ();
                    shot(src, lamp.x() + 0.5 + fx * 6 + ax * 4, lamp.y() + 3.5, lamp.z() + 0.5 + fz * 6 + az * 4, lamp.x() + 0.5, lamp.y() + 3, lamp.z() + 0.5, "lamp");
                }
                for (EdgePlan q : plans)
                    for (EdgePlan.Decor d : q.decor)
                        if (d.type() == EdgePlan.ORCHARD && Math.abs(d.x() - at.getX()) <= radius && Math.abs(d.z() - at.getZ()) <= radius) {
                            double fx = d.toRoad().getStepX(), fz = d.toRoad().getStepZ(), ax = d.along().getStepX(), az = d.along().getStepZ();
                            shot(src, d.x() + 0.5 + fx * 7 - ax * 6, d.y() + 4, d.z() + 0.5 + fz * 7 - az * 6, d.x() + 0.5 + ax * 4, d.y() + 2, d.z() + 0.5 + az * 4, "orchard");
                            break;
                        }
                for (byte type = 0; type <= 2; type++) {
                    for (EdgePlan q : plans) {
                        EdgePlan.Run hit = null;
                        for (EdgePlan.Run r : q.runs) {
                            int mid = (r.s0() + r.s1()) / 2;
                            if (r.type() == type && Math.abs(q.x[mid] - at.getX()) <= radius && Math.abs(q.z[mid] - at.getZ()) <= radius) hit = r;
                        }
                        if (hit == null) continue;
                        int mid = (hit.s0() + hit.s1()) / 2, b = Math.max(0, hit.s0() - 4);
                        double ux = q.x[mid] - q.x[b], uz = q.z[mid] - q.z[b], ul = Math.hypot(ux, uz);
                        int sd = hit.side() == 0 ? 1 : hit.side();
                        double rx = -uz / ul * sd, rz = ux / ul * sd, off = q.hw[mid] + 1.5;
                        // from the far edge of the road, behind the run, looking along the wall line
                        shot(src, q.x[b] - rx * 1.5, q.y[b] + 2.6, q.z[b] - rz * 1.5, q.x[mid] + rx * off, q.y[mid] + 0.6, q.z[mid] + rz * off,
                            type == 0 ? "stonewall" : type == 1 ? "fence" : "hedge");
                        break;
                    }
                }
                if (camp != null && !camp.campBoxes.isEmpty()) {
                    // from the road's nearest point, above the road, looking at the camp
                    var b = camp.campBoxes.getFirst();
                    double mx = (b.minX() + b.maxX()) / 2.0, mz = (b.minZ() + b.maxZ()) / 2.0, my = n.terrain.sample((int) mx, (int) mz).ground();
                    int best2 = 0;
                    for (int j = 0; j < camp.length(); j++)
                        if (Math.hypot(camp.x[j] - mx, camp.z[j] - mz) < Math.hypot(camp.x[best2] - mx, camp.z[best2] - mz)) best2 = j;
                    double rx = camp.x[best2] - (mx - camp.x[best2]) * 0.3, rz = camp.z[best2] - (mz - camp.z[best2]) * 0.3;
                    shot(src, rx, Math.max(camp.y[best2], my) + 7, rz, mx, my + 1, mz, "camp");
                }
            }
            if (k == 0) shot(src, p.x[i] - tx * 20, p.y[i] + 36, p.z[i] - tz * 20, p.x[i] + tx * 10, p.y[i], p.z[i] + tz * 10, "overhead");
        }
        return 1;
    }

    private static void shot(CommandSourceStack src, double x, double y, double z, double lx, double ly, double lz, String label) {
        double dx = lx - x, dy = ly - y, dz = lz - z;
        double yaw = Math.toDegrees(Math.atan2(-dx, dz));
        double pitch = -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        report(src, String.format(java.util.Locale.ROOT, "CR-SHOT %.1f %.1f %.1f %.1f %.1f %s", x, y, z, yaw, pitch, label));
    }

    /** Planned signs, lamps and camps in the area vs what the world has. */
    /** Longest connected fence line beside a road the user accepts (2026-10-13: "fences should not be that long"). */
    static final int MAX_FENCE = 16;

    static int decor(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) return 0;
        BlockPos at = BlockPos.containing(src.getPosition());
        DevCommands.queue(() -> {
            int signs = 0, signsFound = 0, lamps = 0, lampsFound = 0, camps = 0, campsFound = 0, orchards = 0, orchardsFound = 0;
            Set<String> names = new LinkedHashSet<>();
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            var registry = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
            var resolved = ChunkMask.resolveDecor(n.readyPlans());
            for (EdgePlan p : n.readyPlans()) {
                for (EdgePlan.Decor d : p.decor) {
                    if (!resolved.contains(d) || d.type() == EdgePlan.PROP) continue;
                    if (Math.abs(d.x() - at.getX()) > radius || Math.abs(d.z() - at.getZ()) > radius) continue;
                    if (n.oracle.footprint(p.edge.a()).contains(d.x(), d.z(), 1) || n.oracle.footprint(p.edge.b()).contains(d.x(), d.z(), 1)) continue;
                    if (ChunkMask.blockedByStructure(d, n.structureBoxes(d.x() >> 4, d.z() >> 4))) continue;
                    ChunkAccess chunk = level.getChunkSource().getChunk(d.x() >> 4, d.z() >> 4, ChunkStatus.FULL, true);
                    boolean found = false;
                    for (int k = 0; k < 13 * 5 && !found; k++) {
                        int y = (int) d.y() - 5 + k % 13;
                        var nb = k / 13 == 0 ? net.minecraft.core.BlockPos.ZERO : net.minecraft.core.Direction.from2DDataValue(k / 13 - 1).getUnitVec3i();
                        BlockState st = chunk.getBlockState(pos.set(d.x() + nb.getX(), y, d.z() + nb.getZ()));
                        found = d.type() == EdgePlan.SIGN ? st.is(BlockTags.ALL_SIGNS) : d.type() == EdgePlan.ORCHARD ? st.is(Blocks.OAK_LOG) : st.is(Blocks.LANTERN);
                    }
                    // a post planned on another mod's stream or its bridge steps up to 6 along the road and 2 out (RoadPainter.decor)
                    for (int k = 0; k < 15 * 15 * 13 && !found && d.type() != EdgePlan.ORCHARD && io.github.profetgit.countryroads.compat.StreamsReflowing.ON; k++) {
                        BlockState st = level.getBlockState(pos.set(d.x() - 7 + k % 15, (int) d.y() - 5 + k / 225, d.z() - 7 + k / 15 % 15));
                        found = d.type() == EdgePlan.SIGN ? st.is(BlockTags.ALL_SIGNS) : st.is(Blocks.LANTERN);
                    }
                    if (d.type() == EdgePlan.ORCHARD) {
                        orchards++;
                        if (found) orchardsFound++;
                    } else if (d.type() == EdgePlan.SIGN) {
                        signs++;
                        if (found) signsFound++;
                        else report(src, "CR-MISSING sign at " + d.x() + "," + (int) d.y() + "," + d.z());
                        names.add(d.front1());
                    } else {
                        lamps++;
                        if (found) lampsFound++;
                        else report(src, "CR-MISSING lamp at " + d.x() + "," + (int) d.y() + "," + d.z());
                    }
                }
                if (p.campChunk != 0) {
                    var c = net.minecraft.world.level.ChunkPos.unpack(p.campChunk);
                    if (Math.abs((c.x() << 4) - at.getX()) > radius || Math.abs((c.z() << 4) - at.getZ()) > radius) continue;
                    camps++;
                    ChunkAccess chunk = level.getChunkSource().getChunk(c.x(), c.z(), ChunkStatus.FULL, true);
                    var st = registry.get(p.camp).map(h -> chunk.getStartForStructure(h.value())).orElse(null);
                    if (st != null && st.isValid()) campsFound++;
                    report(src, "CR-CAMP " + p.camp + " at " + (c.x() << 4) + "," + (c.z() << 4) + (st != null && st.isValid() ? " present" : " MISSING"));
                }
            }
            int runs = 0, runCols = 0, runHit = 0, fenceSquares = 0, longestFence = 0;
            String squareAt = "";
            for (EdgePlan p : n.readyPlans()) {
                for (EdgePlan.Run r : p.runs) {
                    int mid = (r.s0() + r.s1()) / 2;
                    if (Math.abs(p.x[mid] - at.getX()) > radius || Math.abs(p.z[mid] - at.getZ()) > radius) continue;
                    runs++;
                    if (r.type() == EdgePlan.FENCE) {
                        // fence columns around the run: no 2x2 block of fences (they close into little pens), no long lines
                        it.unimi.dsi.fastutil.longs.LongOpenHashSet cols = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
                        for (int i = Math.max(0, r.s0() - 4); i <= Math.min(p.length() - 1, r.s1() + 4); i++) {
                            int r0 = (int) Math.ceil(p.hw[i]) + 4;
                            for (int dx = -r0; dx <= r0; dx++)
                                for (int dz = -r0; dz <= r0; dz++) {
                                    int x = (int) Math.floor(p.x[i]) + dx, z = (int) Math.floor(p.z[i]) + dz;
                                    long key = net.minecraft.world.level.ChunkPos.pack(x, z);
                                    if (cols.contains(key)) continue;
                                    ChunkAccess chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, true);
                                    for (int y = (int) p.y[i] - 3; y <= (int) p.y[i] + 4; y++)
                                        if (chunk.getBlockState(pos.set(x, y, z)).is(BlockTags.WOODEN_FENCES)) {
                                            cols.add(key);
                                            break;
                                        }
                                }
                        }
                        it.unimi.dsi.fastutil.longs.LongOpenHashSet left = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(cols);
                        for (long c : cols) {
                            int x = net.minecraft.world.level.ChunkPos.getX(c), z = net.minecraft.world.level.ChunkPos.getZ(c);
                            if (cols.contains(net.minecraft.world.level.ChunkPos.pack(x + 1, z)) && cols.contains(net.minecraft.world.level.ChunkPos.pack(x, z + 1))
                                && cols.contains(net.minecraft.world.level.ChunkPos.pack(x + 1, z + 1))) {
                                fenceSquares++;
                                squareAt = x + "," + z;
                            }
                        }
                        while (!left.isEmpty()) {
                            long c0 = left.iterator().nextLong();
                            left.remove(c0);
                            it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue q = new it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue();
                            q.enqueue(c0);
                            int size = 0;
                            while (!q.isEmpty()) {
                                long c = q.dequeueLong();
                                size++;
                                int x = net.minecraft.world.level.ChunkPos.getX(c), z = net.minecraft.world.level.ChunkPos.getZ(c);
                                for (long nb : new long[]{net.minecraft.world.level.ChunkPos.pack(x + 1, z), net.minecraft.world.level.ChunkPos.pack(x - 1, z),
                                    net.minecraft.world.level.ChunkPos.pack(x, z + 1), net.minecraft.world.level.ChunkPos.pack(x, z - 1)})
                                    if (left.remove(nb)) q.enqueue(nb);
                            }
                            longestFence = Math.max(longestFence, size);
                        }
                    }
                    for (int i = r.s0() + 1; i < r.s1() - 1; i += 2) {
                        float tx = (float) (p.x[i + 1] - p.x[i - 1]), tz = (float) (p.z[i + 1] - p.z[i - 1]), len = (float) Math.hypot(tx, tz);
                        for (int side = -1; side <= 1; side += 2) {
                            if (r.side() != 0 && r.side() != side) continue;
                            float off = p.hw[i] + 1.5f;
                            int x = (int) Math.floor(p.x[i] - tz / len * side * off), z = (int) Math.floor(p.z[i] + tx / len * side * off);
                            ChunkAccess chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, true);
                            runCols++;
                            boolean hit = false;
                            for (int y = (int) p.y[i] - 2; y <= (int) p.y[i] + 3 && !hit; y++) {
                                BlockState st = chunk.getBlockState(pos.set(x, y, z));
                                hit = st.is(BlockTags.FENCES) || st.is(BlockTags.LEAVES) || st.is(BlockTags.WALLS) || st.is(BlockTags.SLABS) || st.is(BlockTags.STAIRS)
                                    || st.is(Blocks.COBBLESTONE) || st.is(Blocks.MOSSY_COBBLESTONE) || st.is(Blocks.ANDESITE) || st.is(Blocks.STONE);
                            }
                            if (hit) runHit++;
                        }
                    }
                }
            }
            report(src, "CR-RUNS runs=" + runs + " columnsWithWallOrFence=" + runHit + "/" + runCols + " fenceSquares=" + fenceSquares
                + (squareAt.isEmpty() ? "" : " (" + squareAt + ")") + " longestFence=" + longestFence);
            String verdict = signsFound == signs && campsFound == camps && lampsFound >= lamps * 0.8 && fenceSquares == 0 && longestFence <= MAX_FENCE ? "PASS" : "FAIL";
            report(src, "CR-DECOR " + verdict + " signs=" + signsFound + "/" + signs + " lamps=" + lampsFound + "/" + lamps + " camps=" + campsFound + "/" + camps + " orchardTrees=" + orchardsFound + "/" + orchards + " names=" + names);
            return true;
        });
        return 1;
    }

    /** Saved road columns match the plan, and monsters may not spawn on them (spawner rule called directly). */
    static int perks(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) return 0;
        int[] a = area(src, radius);
        DevCommands.queue(() -> {
            long planned = 0, saved = 0, mismatch = 0, tested = 0, blocked = 0, offTested = 0, offAllowed = 0;
            try {
                for (int k = 0; k < a[2] * a[2]; k++) {
                    int cx = a[0] + k % a[2], cz = a[1] + k / a[2];
                    ChunkMask mask = n.mask(cx, cz);
                    if (!mask.any()) continue;
                    var chunk = (net.minecraft.world.level.chunk.LevelChunk) level.getChunk(cx, cz);
                    var cols = io.github.profetgit.countryroads.world.RoadColumns.get(chunk);
                    var streets = n.streets(cx, cz);
                    for (int lz = 0; lz < 16; lz++)
                        for (int lx = 0; lx < 16; lx++) {
                            int c = ChunkMask.idx(lx, lz);
                            boolean plan = mask.in[c] >= 0;
                            boolean have = cols != null && cols.road(lx, lz);
                            boolean street = false;
                            for (var b : streets) street |= b.contains((cx << 4) + lx, (cz << 4) + lz);
                            if (plan) planned++;
                            if (have) saved++;
                            if (plan != have && !(street && have)) mismatch++;
                            int x = (cx << 4) + lx, z = (cz << 4) + lz;
                            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                            //? if >=26.3 {
                            var mobs = level.getChunkSource().getGenerator().getMobsAt(level, level.structureManager(), net.minecraft.world.entity.MobCategory.MONSTER, new BlockPos(x, y, z)).unwrap();
                            //?} else {
                            /*var mobs = level.getChunkSource().getGenerator().getMobsAt(level.getBiome(new BlockPos(x, y, z)), level.structureManager(), net.minecraft.world.entity.MobCategory.MONSTER, new BlockPos(x, y, z)).unwrap();
                            *///?}
                            var zombie = mobs.stream().map(w -> w.value()).filter(d -> d.type() == net.minecraft.world.entity.EntityTypes.ZOMBIE).findFirst().orElse(null);
                            if (zombie == null) continue;
                            if (have && cols.open(lx, lz) && (x + z) % 7 == 0) {
                                tested++;
                                if (!io.github.profetgit.countryroads.mixin.NaturalSpawnerInvoker.countryroads$valid(level, net.minecraft.world.entity.MobCategory.MONSTER, level.structureManager(),
                                    level.getChunkSource().getGenerator(), zombie, new BlockPos.MutableBlockPos(x, y, z), 600.0)) blocked++;
                            } else if (!have && mask.in[c] < -3 && (x + z) % 7 == 0 && offTested < 400) {
                                offTested++;
                                if (io.github.profetgit.countryroads.mixin.NaturalSpawnerInvoker.countryroads$valid(level, net.minecraft.world.entity.MobCategory.MONSTER, level.structureManager(),
                                    level.getChunkSource().getGenerator(), zombie, new BlockPos.MutableBlockPos(x, y, z), 600.0)) offAllowed++;
                            }
                        }
                }
            } catch (RuntimeException e) {
                report(src, "CR-PERKS FAIL " + e);
                return true;
            }
            String verdict = planned > 0 && mismatch == 0 && blocked == tested && offAllowed > 0 ? "PASS" : "FAIL";
            report(src, "CR-PERKS " + verdict + " plannedColumns=" + planned + " savedColumns=" + saved + " mismatch=" + mismatch
                + " monsterOnRoadBlocked=" + blocked + "/" + tested + " monsterOffRoadAllowed=" + offAllowed + "/" + offTested);
            return true;
        });
        return 1;
    }

    /** kind letter + rounded y per sample, for reading a crossing's profile. */
    private static String profileText(EdgePlan p, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int k = Math.max(0, from); k <= Math.min(p.length() - 1, to); k++)
            sb.append(p.wet != null && !p.wet[k] ? Character.toLowerCase("GCBWT".charAt(p.kind[k])) : "GCBWT".charAt(p.kind[k])).append(Math.round(p.y[k])).append(System.getProperty("crxz") != null ? "@" + Math.round(p.x[k] * 10) / 10.0 + "," + Math.round(p.z[k] * 10) / 10.0 : "").append(' ');
        return sb.toString().trim();
    }

    static int roads(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) {
            report(src, "CR-ROADS none");
            return 0;
        }
        BlockPos at = BlockPos.containing(src.getPosition());
        Set<Edge> edges = new LinkedHashSet<>();
        for (int rx = (at.getX() - radius) >> 9; rx <= (at.getX() + radius) >> 9; rx++)
            for (int rz = (at.getZ() - radius) >> 9; rz <= (at.getZ() + radius) >> 9; rz++)
                edges.addAll(n.edgesInRegion(rx, rz));
        List<Edge> list = new ArrayList<>(edges);
        int[] next = {0}, ok = {0};
        long[] len = {0, 0, 0, 0, 0, 0, 0};
        DevCommands.queue(() -> {
            if (next[0] < list.size()) {
                Edge e = list.get(next[0]++);
                EdgePlan p = n.plan(e).join();
                if (p != null) {
                    ok[0]++;
                    len[0] += p.length();
                    for (int k = 0; k < p.length(); k++) {
                        if (p.kind[k] == EdgePlan.BRIDGE) len[1]++;
                        if (p.kind[k] == EdgePlan.BOARDWALK) len[2]++;
                        if (p.kind[k] == EdgePlan.BRIDGE && p.wet != null && p.wet[k]) len[3]++;
                    }
                    int[] or = p.openRuns();
                    len[5] += or[0];
                    len[6] += or[1];
                    if (p.wet != null && (p.wet[0] || p.wet[p.length() - 1])) {
                        len[4]++;
                        CountryRoads.LOG.info("CR-WETEND " + e.a().pos().toShortString() + " -> " + e.b().pos().toShortString() + " start=" + (p.wet[0] ? "wet" : "dry") + " end=" + (p.wet[p.length() - 1] ? "wet" : "dry")
                            + " s0=" + (int) p.x[0] + "," + (int) p.z[0] + " kind0=" + p.kind[0] + " kindN=" + p.kind[p.length() - 1]);
                    }
                }
                String line = "CR-ROAD " + (p == null ? "" : p.style + " ") + e.a().pos().toShortString() + " -> " + e.b().pos().toShortString() + " straight=" + (int) e.length()
                    + (p == null ? " NONE" : " length=" + p.length() + " ms=" + p.routeNanos / 1_000_000 + " s0=" + (int) p.x[0] + "," + (int) p.z[0]
                    + (p.length() > 17 ? " s17=" + (int) p.x[17] + "," + (int) p.z[17] : "")) + " trunks=" + n.trunkDeps(e).size();
                CountryRoads.LOG.info(line);
                if (p != null && p.wetFill != null)
                    for (int i = 0; i < p.length(); ) {
                        // ground over water: the painter fills it from the bed (dirt, then a rubble wall)
                        if (p.kind[i] != EdgePlan.GROUND || p.wetFill[i] < 3) {
                            i++;
                            continue;
                        }
                        int j = i, deepest = i;
                        while (j + 1 < p.length() && p.kind[j + 1] == EdgePlan.GROUND && (p.wetFill[j + 1] >= 3 || j + 2 < p.length() && p.wetFill[j + 2] >= 3 && p.kind[j + 2] == EdgePlan.GROUND)) {
                            j++;
                            if (p.wetFill[j] > p.wetFill[deepest]) deepest = j;
                        }
                        report(src, "CR-WETFILL at " + (int) p.x[deepest] + " " + Math.round(p.y[deepest]) + " " + (int) p.z[deepest] + " len=" + (j - i + 1) + " fill=" + p.wetFill[deepest] + " from=" + i + "/" + p.length()
                            + " ys=" + profileText(p, Math.max(0, i - 6), Math.min(p.length() - 1, j + 6)));
                        i = j + 1;
                    }
                if (p != null && p.ground != null) {
                    // embankments: GROUND runs standing 4+ above the natural ground; bridges: longest, sharpest turn on a deck
                    int fillLen = 0, fillMax = 0, fillAt = -1, topAt = -1, maxBridge = 0, bridgeAt = -1;
                    double bend = 0;
                    int bendAt = -1;
                    for (int i = 0; i < p.length(); ) {
                        int j = i;
                        while (j + 1 < p.length() && p.kind[j + 1] == p.kind[i]) j++;
                        if (p.kind[i] == EdgePlan.BRIDGE) {
                            if (j - i + 1 > maxBridge) {
                                maxBridge = j - i + 1;
                                bridgeAt = i;
                            }
                            for (int k = i + 3; k + 3 <= j; k++) {
                                double h1 = Math.atan2(p.z[k] - p.z[k - 3], p.x[k] - p.x[k - 3]), h2 = Math.atan2(p.z[k + 3] - p.z[k], p.x[k + 3] - p.x[k]);
                                double d = Math.abs(Math.toDegrees(Math.atan2(Math.sin(h2 - h1), Math.cos(h2 - h1))));
                                if (d > bend) {
                                    bend = d;
                                    bendAt = k;
                                }
                            }
                        }
                        i = j + 1;
                    }
                    for (int i = 0; i < p.length(); ) {
                        if (p.kind[i] != EdgePlan.GROUND || p.y[i] - p.ground[i] < 4) {
                            i++;
                            continue;
                        }
                        int j = i, top = 0;
                        while (j + 1 < p.length() && p.kind[j + 1] == EdgePlan.GROUND && p.y[j + 1] - p.ground[j + 1] >= 4) j++;
                        int tk = i;
                        for (int k = i; k <= j; k++) if (Math.round(p.y[k] - p.ground[k]) > top) {
                            top = Math.round(p.y[k] - p.ground[k]);
                            tk = k;
                        }
                        if (j - i + 1 > fillLen) {
                            fillLen = j - i + 1;
                            fillAt = i;
                        }
                        if (top > fillMax) {
                            fillMax = top;
                            topAt = tk;
                        }
                        i = j + 1;
                    }
                    report(src, "CR-ROADSTAT " + e.a().pos().toShortString() + " -> " + e.b().pos().toShortString() + " bridgeMax=" + maxBridge
                        + (bridgeAt >= 0 ? "@" + (int) p.x[bridgeAt] + "," + (int) p.z[bridgeAt] : "") + " deckBend=" + Math.round(bend)
                        + (bendAt >= 0 ? "@" + (int) p.x[bendAt] + "," + (int) p.z[bendAt] : "") + " fillRun=" + fillLen
                        + (fillAt >= 0 ? "@" + (int) p.x[fillAt] + "," + (int) p.z[fillAt] : "") + " fillMax=" + fillMax + (topAt >= 0 ? "@" + (int) p.x[topAt] + "," + (int) p.z[topAt] + (p.wet != null && p.wet[topAt] ? "w" : "") : ""));
                    String dump = System.getProperty("countryroads.dumpRoad");
                    if (dump != null) {
                        boolean near = false;
                        for (String pt : dump.split(";")) {
                            String[] d = pt.split(",");
                            float dx0 = Float.parseFloat(d[0]), dz0 = Float.parseFloat(d[1]);
                            for (int k = 0; k < p.length() && !near; k++) near = Math.abs(p.x[k] - dx0) < 6 && Math.abs(p.z[k] - dz0) < 6;
                        }
                        if (near) {
                            StringBuilder sb = new StringBuilder("CR-DUMP " + e.a().pos().toShortString() + " n=" + p.length() + " ");
                            for (int k = 0; k < p.length(); k++)
                                sb.append(k).append(':').append("GCBWT".charAt(p.kind[k])).append(p.wet != null && p.wet[k] ? "w" : "").append(Math.round(p.y[k])).append('/').append(Math.round(p.ground[k]))
                                    .append('@').append((int) p.x[k]).append(',').append((int) p.z[k]).append(' ');
                            CountryRoads.LOG.info(sb.toString());
                        }
                    }
                }
                if (p != null && p.bridge != null)
                    for (int i = 0; i < p.length(); i += Math.max(1, p.runLen[i])) {
                        if (p.kind[i] == EdgePlan.BOARDWALK) {
                            int mid = i + p.runLen[i] / 2, e2 = i + p.runLen[i] - 1;
                            report(src, "CR-WALKWAY at " + (int) p.x[mid] + " " + Math.round(p.y[mid]) + " " + (int) p.z[mid] + " len=" + p.runLen[i]
                                + " dir=" + Math.round(Math.toDegrees(Math.atan2(p.z[e2] - p.z[i], p.x[e2] - p.x[i]))));
                        }
                        if (p.kind[i] != EdgePlan.BRIDGE) continue;
                        int mid = i + p.runLen[i] / 2, e2 = i + p.runLen[i] - 1;
                        double cx = p.x[e2] - p.x[i], cz = p.z[e2] - p.z[i];
                        float dev = 0, cl = (float) Math.hypot(cx, cz);
                        for (int k = i; k <= e2 && cl > 0; k++) dev = (float) Math.max(dev, Math.abs((p.x[k] - p.x[i]) * cz - (p.z[k] - p.z[i]) * cx) / cl);
                        report(src, "CR-BRIDGE at " + (int) p.x[mid] + " " + Math.round(p.y[mid]) + " " + (int) p.z[mid] + " len=" + p.runLen[i]
                            + " style=" + (p.bridge[i] == EdgePlan.STONE ? "stone" : "timber") + " rise=" + p.bridgeRise[i] + " woods=" + p.bridgeWood[i] + " dev=" + Math.round(dev * 10) / 10f + " from=" + i + "/" + p.length() + " conn=" + p.connA + "/" + p.connB + (p.runLen[i] > 20 ? " ys=" + profileText(p, i - 8, e2 + 8) : "")
                            + " dir=" + Math.round(Math.toDegrees(Math.atan2(p.z[i + p.runLen[i] - 1] - p.z[i], p.x[i + p.runLen[i] - 1] - p.x[i]))));
                    }
                return false;
            }
            report(src, "CR-ROADS edges=" + list.size() + " routed=" + ok[0] + " totalLength=" + len[0]
                + " bridgeSamples=" + len[1] + " boardwalkSamples=" + len[2] + " bridgeOverWater=" + len[3] + " wetEnds=" + len[4] + " openCrossings=" + len[5] + " openJoinedInWater=" + len[6]);
            return true;
        });
        return 1;
    }

    /** Road samples every 24 blocks grouped by biome: CR-RBIOME biome palette count, then up to 4 example positions. */
    static int roadBiomes(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) return 0;
        BlockPos at = BlockPos.containing(src.getPosition());
        Set<Edge> edges = new LinkedHashSet<>();
        for (int rx = (at.getX() - radius) >> 9; rx <= (at.getX() + radius) >> 9; rx++)
            for (int rz = (at.getZ() - radius) >> 9; rz <= (at.getZ() + radius) >> 9; rz++)
                edges.addAll(n.edgesInRegion(rx, rz));
        List<Edge> list = new ArrayList<>(edges);
        java.util.Map<String, List<String>> seen = new java.util.TreeMap<>();
        int[] next = {0};
        DevCommands.queue(() -> {
            if (next[0] < list.size()) {
                EdgePlan p = n.plan(list.get(next[0]++)).join();
                if (p == null) return false;
                for (int i = 0; i < p.length(); i += 24) {
                    int x = (int) p.x[i], z = (int) p.z[i], y = Math.round(p.y[i]);
                    if (Math.abs(x - at.getX()) > radius || Math.abs(z - at.getZ()) > radius) continue;
                    var b = io.github.profetgit.countryroads.world.GenCompat.noiseBiome(level, x >> 2, y >> 2, z >> 2);
                    String key = b.unwrapKey().map(k -> k.identifier().getPath()).orElse("?") + " " + io.github.profetgit.countryroads.paint.Palette.surface(b).name();
                    seen.computeIfAbsent(key, k -> new ArrayList<>()).add(x + "," + y + "," + z + (p.kind[i] == EdgePlan.GROUND ? "" : "/k" + p.kind[i]));
                }
                for (EdgePlan.Run r : p.runs) {
                    int i = (r.s0() + r.s1()) / 2, x = (int) p.x[i], z = (int) p.z[i], y = Math.round(p.y[i]);
                    if (Math.abs(x - at.getX()) > radius || Math.abs(z - at.getZ()) > radius) continue;
                    var b = io.github.profetgit.countryroads.world.GenCompat.noiseBiome(level, x >> 2, y >> 2, z >> 2);
                    CountryRoads.LOG.info("CR-RUNAT " + (r.type() == EdgePlan.FENCE ? "fence" : r.type() == EdgePlan.STONE_WALL ? "wall" : "hedge")
                        + " " + io.github.profetgit.countryroads.paint.Palette.surface(b).name() + " " + x + "," + y + "," + z + " len=" + (r.s1() - r.s0()) + " side=" + r.side());
                }
                return false;
            }
            for (var e : seen.entrySet()) {
                List<String> v = e.getValue();
                List<String> pick = new ArrayList<>();
                for (int k = 0; k < v.size() && pick.size() < 6; k += Math.max(1, v.size() / 6)) pick.add(v.get(k));
                report(src, "CR-RBIOME " + e.getKey() + " samples=" + v.size() + " at " + pick);
            }
            return true;
        });
        return 1;
    }
}
