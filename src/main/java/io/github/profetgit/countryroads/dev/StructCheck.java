package io.github.profetgit.countryroads.dev;

import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.plan.ChunkMask;
import io.github.profetgit.countryroads.plan.RoadNetwork;
import io.github.profetgit.countryroads.world.NbtCompat;
import io.github.profetgit.countryroads.world.RoadColumns;
import io.github.profetgit.countryroads.world.StructureOracle;
import io.github.profetgit.countryroads.world.VillageOracle;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;

/**
 * Painted road columns inside structure piece boxes at the road's height (road y within the box, -1..+2): a road cut
 * through the structure. Village street/terminator pieces (VillageOracle.isStreet: modded streets too) are counted apart
 * (roads dock there on purpose), and so are a street-less village's door walks (its road docks at a door) and columns
 * the road mask has no road on (street blocks swapped in place).
 */
final class StructCheck {
    private StructCheck() {}

    private static void report(CommandSourceStack src, String line) {
        CountryRoads.LOG.info(line);
        src.sendSuccess(() -> Component.literal(line), false);
    }

    static int run(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) {
            report(src, "CR-STRUCT FAIL no road network in this level");
            return 0;
        }
        BlockPos at = BlockPos.containing(src.getPosition());
        int r = radius >> 4, x0 = (at.getX() >> 4) - r, z0 = (at.getZ() >> 4) - r, side = 2 * r + 1, total = side * side;
        int[] next = {0};
        Long2IntOpenHashMap roadY = new Long2IntOpenHashMap();
        roadY.defaultReturnValue(Integer.MIN_VALUE);
        // road columns the mask has no road on: village street blocks StreetPainter swapped at the same height (in a
        // town centre's or house's box when a street template reaches into it), house paths; never a cut
        it.unimi.dsi.fastutil.longs.LongOpenHashSet unmasked = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        List<Object[]> starts = new ArrayList<>();
        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Gaps gaps = new Gaps(n, x0, z0, side);
        DevCommands.queue(() -> {
            long until = System.nanoTime() + 45_000_000L;
            while (next[0] < total && System.nanoTime() < until) {
                int i = next[0]++;
                int cx = x0 + i % side, cz = z0 + i / side;
                ChunkAccess chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, true);
                for (Map.Entry<Structure, StructureStart> e : chunk.getAllStarts().entrySet())
                    if (e.getValue().isValid()) starts.add(new Object[]{String.valueOf(registry.getKey(e.getKey())), e.getValue()});
                gaps.chunk(cx, cz);
                RoadColumns cols = RoadColumns.get(chunk);
                if (cols == null || !cols.any()) continue;
                ChunkMask m = n.mask(cx, cz);
                for (int c = 0; c < 256; c++) {
                    int lx = c & 15, lz = c >> 4;
                    if (!cols.road(lx, lz)) continue;
                    int y = m.any() ? (int) Math.floor(m.surface(ChunkMask.idx(lx, lz))) : Integer.MIN_VALUE;
                    roadY.put(BlockPos.asLong((cx << 4) + lx, 0, (cz << 4) + lz), y);
                    if (m.any() && m.in[ChunkMask.idx(lx, lz)] == Float.NEGATIVE_INFINITY) unmasked.add(BlockPos.asLong((cx << 4) + lx, 0, (cz << 4) + lz));
                }
            }
            if (next[0] < total) return false;
            Map<String, int[]> per = new TreeMap<>();
            int shown = 0;
            long hitCols = 0;
            for (Object[] s : starts) {
                String id = (String) s[0];
                StructureStart st = (StructureStart) s[1];
                int[] agg = per.computeIfAbsent(id, k -> new int[7]);
                agg[0]++;
                int cols = 0, streetCols = 0, repaintCols = 0, doorCols = 0, inPred = 0, inPredOther = 0;
                String firstPiece = null;
                int[] firstAt = null;
                // a village: the planner's prediction of it (a cut inside its predicted pieces means the mask let the road
                // through; outside them, the prediction missed the real layout)
                VillageOracle.Footprint pred = null;
                String predAt = null;
                int cx0 = st.getChunkPos().x(), cz0 = st.getChunkPos().z();
                for (var v : n.oracle.find(cx0 - 1, cz0 - 1, cx0 + 1, cz0 + 1))
                    if (v.structure().toString().equals(id)) {
                        pred = n.oracle.footprint(v);
                        predAt = v.chunk().x() + "," + v.chunk().z();
                    }
                for (StructurePiece p : st.getPieces()) {
                    BoundingBox b = p.getBoundingBox();
                    agg[6] = Math.max(agg[6], Math.max(Math.max(Math.abs((b.minX() >> 4) - cx0), Math.abs((b.maxX() >> 4) - cx0)), Math.max(Math.abs((b.minZ() >> 4) - cz0), Math.abs((b.maxZ() >> 4) - cz0))));
                    boolean street = false;
                    String name = p.getClass().getSimpleName();
                    if (p instanceof PoolElementStructurePiece pe) {
                        String el = pe.getElement().toString();
                        street = pred != null && (VillageOracle.isStreet(pe, el) || el.contains("/terminators/"));
                        int a = el.indexOf("Left["), bb = el.indexOf(']', a + 1);
                        name = a >= 0 && bb > a ? el.substring(a + 5, bb) : el;
                    }
                    // a Better Mineshafts entrance: what it really placed, not its 49 block box up to the sky; a road
                    // on the ground above the roof is no cut there
                    boolean entrance = p.getClass().getSimpleName().equals("VerticalEntrance");
                    for (BoundingBox solid : entrance ? placed(level, p, src) : List.of(b))
                    for (int x = solid.minX(); x <= solid.maxX(); x++)
                        for (int z = solid.minZ(); z <= solid.maxZ(); z++) {
                            int y = roadY.get(BlockPos.asLong(x, 0, z));
                            if (y == Integer.MIN_VALUE || y < solid.minY() - 1 || y > solid.maxY() + (entrance ? 0 : 2)) continue;
                            if (street) streetCols++;
                            else if (unmasked.contains(BlockPos.asLong(x, 0, z))) repaintCols++;
                            else if (pred != null && pred.onDoorWalk(x, z)) doorCols++;
                            else {
                                cols++;
                                if (pred != null && pred.contains(x, z, 0)) inPred++;
                                if (pred != null && pred.inOther(x, z, 0)) inPredOther++;
                                if (firstAt == null) {
                                    firstAt = new int[]{x, y, z};
                                    firstPiece = name;
                                }
                            }
                        }
                }
                agg[3] += streetCols;
                agg[4] += repaintCols;
                agg[5] += doorCols;
                if (cols > 0) {
                    agg[1]++;
                    agg[2] += cols;
                    hitCols += cols;
                    int fx = firstAt[0], fz = firstAt[2];
                    if (shown++ < 60)
                        report(src, "CR-STRUCT-HIT " + id + " start=" + st.getChunkPos().x() + "," + st.getChunkPos().z() + " cols=" + cols
                            + " at " + firstAt[0] + " " + firstAt[1] + " " + firstAt[2] + " piece=" + firstPiece
                            + " oracleBox=" + n.structureBoxes(firstAt[0] >> 4, firstAt[2] >> 4).stream().anyMatch(bb -> bb.isInside(fx, bb.minY(), fz))
                            + " startDist=" + Math.max(Math.abs((firstAt[0] >> 4) - cx0), Math.abs((firstAt[2] >> 4) - cz0))
                            + (pred == null ? "" : " predicted=" + predAt + " pieces=" + pred.pieces().size() + "/" + st.getPieces().size()
                                + " inPredicted=" + inPred + " inPredictedHouses=" + inPredOther));
                }
            }
            for (Map.Entry<String, int[]> e : per.entrySet()) {
                int[] v = e.getValue();
                report(src, "CR-STRUCT-TYPE " + e.getKey() + " starts=" + v[0] + " cut=" + v[1] + " cols=" + v[2] + " reach=" + v[6] + (v[3] > 0 ? " streetCols=" + v[3] : "")
                    + (v[4] > 0 ? " repaintCols=" + v[4] : "") + (v[5] > 0 ? " doorCols=" + v[5] : ""));
            }
            gaps.report(src);
            report(src, "CR-STRUCT " + (hitCols == 0 ? "PASS" : "FAIL") + " chunks=" + total + " roadCols=" + roadY.size() + " starts=" + starts.size() + " cutCols=" + hitCols);
            return true;
        });
        return 1;
    }

    /** The shaft and surface tunnel a Better Mineshafts entrance piece built, from what it saved; empty when it built none. */
    private static List<BoundingBox> placed(ServerLevel level, StructurePiece piece, CommandSourceStack src) {
        CompoundTag tag = piece.createTag(StructurePieceSerializationContext.fromLevel(level));
        BoundingBox b = piece.getBoundingBox();
        int x = (b.minX() + b.maxX()) / 2, z = (b.minZ() + b.maxZ()) / 2;
        if (NbtCompat.intOr(tag, "hasTunnel", 0) == 0) {
            report(src, "CR-STRUCT-SHAFT at " + x + " " + z + " none");
            return List.of();
        }
        int floor = b.minY() + NbtCompat.intOr(tag, "floorAltitude", 0), end = NbtCompat.intOr(tag, "tunnelLen", 0) + 2;
        Direction d = Direction.from2DDataValue(NbtCompat.intOr(tag, "tunnelDir", 0));
        int wx = 2 * Math.abs(d.getStepZ()), wz = 2 * Math.abs(d.getStepX());
        report(src, "CR-STRUCT-SHAFT at " + x + " " + z + " tunnel=" + d.getName() + " mouth=" + (x + d.getStepX() * end) + " " + floor + " " + (z + d.getStepZ() * end));
        return List.of(new BoundingBox(x - 2, b.minY(), z - 2, x + 2, floor + 4, z + 2),
            BoundingBox.fromCorners(new BlockPos(x - wx, floor, z - wz), new BlockPos(x + d.getStepX() * end + wx, floor + 4, z + d.getStepZ() * end + wz)));
    }

    /** Planned road columns that predicted structure boxes take out of the masks, by structure and start. */
    private static final class Gaps {
        private final RoadNetwork n;
        private final List<StructureOracle.Site> sites;
        private final Map<StructureOracle.Site, List<int[]>> lost = new IdentityHashMap<>();
        private int total;

        Gaps(RoadNetwork n, int x0, int z0, int side) {
            this.n = n;
            this.sites = n.structures == null ? List.of() : n.structures.find(x0 - 9, z0 - 9, x0 + side + 8, z0 + side + 8, false);
        }

        void chunk(int cx, int cz) {
            int r = RoadNetwork.STRUCT_REACH, x0 = (cx << 4) - r, z0 = (cz << 4) - r, x1 = (cx << 4) + 15 + r, z1 = (cz << 4) + 15 + r;
            Map<StructureOracle.Site, List<BoundingBox>> near = new IdentityHashMap<>();
            for (StructureOracle.Site s : sites)
                for (BoundingBox b : s.boxes())
                    if (b.maxX() >= x0 && b.minX() <= x1 && b.maxZ() >= z0 && b.minZ() <= z1) near.computeIfAbsent(s, k -> new ArrayList<>()).add(b);
            if (near.isEmpty()) return;
            ChunkMask open = n.maskWith(cx, cz, List::of);
            if (!open.any()) return;
            boolean[] gone = new boolean[256];
            near.forEach((site, boxes) -> {
                ChunkMask m = n.maskWith(cx, cz, () -> boxes);
                for (int c = 0; c < 256; c++) {
                    if (open.in[c] < 0 || m.in[c] >= 0) continue;
                    lost.computeIfAbsent(site, k -> new ArrayList<>()).add(new int[]{(cx << 4) + (c & 15), (int) Math.floor(open.surface(c)), (cz << 4) + (c >> 4)});
                    gone[c] = true;
                }
            });
            for (boolean g : gone) if (g) total++;
        }

        void report(CommandSourceStack src) {
            Map<String, List<List<int[]>>> per = new TreeMap<>();
            lost.forEach((site, cols) -> per.computeIfAbsent(site.id(), k -> new ArrayList<>()).add(cols));
            List<int[]> longest = null;
            int starts = 0;
            for (Map.Entry<String, List<List<int[]>>> e : per.entrySet()) {
                List<List<int[]>> gaps = e.getValue();
                gaps.sort(Comparator.<List<int[]>>comparingInt(List::size).reversed().thenComparingInt(g -> g.getFirst()[0]).thenComparingInt(g -> g.getFirst()[2]));
                int cols = 0;
                for (List<int[]> g : gaps) cols += g.size();
                starts += gaps.size();
                if (longest == null || gaps.getFirst().size() > longest.size()) longest = gaps.getFirst();
                for (List<int[]> g : gaps.subList(0, Math.min(12, gaps.size())))
                    StructCheck.report(src, "CR-STRUCT-GAPAT " + e.getKey() + " cols=" + g.size() + " at " + middle(g));
                StructCheck.report(src, "CR-STRUCT-GAP " + e.getKey() + " starts=" + gaps.size() + " cols=" + cols + " at " + middle(gaps.getFirst()));
            }
            StructCheck.report(src, "CR-STRUCT-GAP total starts=" + starts + " cols=" + total + (longest == null ? "" : " at " + middle(longest)));
        }

        /** The lost column nearest the middle of a gap. */
        private static String middle(List<int[]> cols) {
            double x = 0, z = 0;
            for (int[] c : cols) {
                x += c[0];
                z += c[2];
            }
            double mx = x / cols.size(), mz = z / cols.size();
            int[] best = Collections.min(cols, Comparator.comparingDouble(c -> Math.hypot(c[0] - mx, c[2] - mz)));
            return best[0] + " " + best[1] + " " + best[2];
        }
    }
}
