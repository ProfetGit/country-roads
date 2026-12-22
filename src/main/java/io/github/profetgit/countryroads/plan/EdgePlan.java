package io.github.profetgit.countryroads.plan;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.ChunkPos;

/**
 * One road between two villages: a centreline sampled every block (x, z), its planned surface Y (blocks, before
 * half-step rounding), half-width and segment kind, plus an index from chunk to the segments that can touch it.
 */
public final class EdgePlan {
    public static final byte GROUND = 0, CAUSEWAY = 1, BRIDGE = 2, BOARDWALK = 3, TUNNEL = 4;
    /**
     * Columns this far outside the road edge still carry mask data: trees whose trunk stands this close are not
     * placed (a big oak's branches reach about this far, and a bank cut beneath them would leave the crown hanging).
     * Banks and other shaping stop at RoadPainter.BANK_REACH.
     */
    public static final float REACH = 9f;

    public final Edge edge;
    public final double[] x, z;
    public final float[] y, hw;
    public final byte[] kind;
    /** Length of the run of equal kind this sample is in, and distance (samples) to the nearer end of that run. */
    public final short[] runLen, runPos;
    /** Samples from the start of the run of equal kind. */
    public final short[] runAt;
    public static final byte TIMBER = 0, STONE = 1;
    /** Per bridge crossing (same value over the whole run): TIMBER or STONE, wood pair (Palette.bridgeWoods index), arch rise. */
    public byte[] bridge, bridgeWood, bridgeRise;
    /** Samples laid on an earlier road's exact line (a shared trunk): that road paints them, this one does not. */
    public boolean[] shared;
    /** Dev: samples whose height was fixed (a shared road, a street end). */
    public boolean[] pinned;
    /** Dev: whether the terrain sample under each sample had water above its ground. */
    public boolean[] wet;
    /** Dev: road height minus the terrain sample's ground (the fill a GROUND sample needs), where the sample is wet; else 0. */
    public byte[] wetFill;
    /** Bridges off: samples of an open crossing (a river or lake the road does not bridge): nothing is painted there. Null when bridges are on. */
    public boolean[] open;

    /** Dev: open crossings (runs of open samples) and how many of them hold a sample another road paints (a join in the water). */
    public int[] openRuns() {
        int runs = 0, joined = 0;
        for (int i = 0; open != null && i < open.length; ) {
            if (!open[i]) {
                i++;
                continue;
            }
            runs++;
            boolean sh = false;
            for (; i < open.length && open[i]; i++) sh |= shared != null && shared[i];
            if (sh) joined++;
        }
        return new int[]{runs, joined};
    }
    /** Planner's natural ground per sample (dev stats: fill heights). */
    public float[] ground;
    /** Wood style for decks: 0 spruce, 1 oak, 2 mangrove, 3 dark oak. */
    public final byte[] wood;
    public final long routeNanos;
    /** Signposts and lamp posts beside the road, at exact columns (Y found at paint time). */
    public final java.util.List<Decor> decor = new java.util.ArrayList<>();
    /** A wayside camp: its start chunk (0 when none), structure id and piece boxes the road keeps clear of. */
    public long campChunk;
    public net.minecraft.resources.Identifier camp;
    public java.util.List<net.minecraft.world.level.levelgen.structure.BoundingBox> campBoxes = java.util.List.of();
    public String nameA = "", nameB = "";
    /** Samples at the start (a) and end (b) that run inside the village, from its street (the dock) out to open ground. */
    public int connA, connB;
    /** The road's surface design, and the samples past a connector over which it takes over from the plain lane. */
    public io.github.profetgit.countryroads.paint.RoadStyle style = io.github.profetgit.countryroads.paint.RoadStyle.LANE;

    /** The design at sample s: the plain lane inside a village, mixed column by column (h: the column's hash) into the road's own just past it. */
    public io.github.profetgit.countryroads.paint.RoadStyle styleAt(float s, long h) {
        float d = Math.min(s - connA, x.length - 1 - connB - s);
        return d < Planner.STYLE_EASE * (((h >>> 34) & 1023) / 1024f) ? io.github.profetgit.countryroads.paint.RoadStyle.LANE : style;
    }

    public static final byte SIGN = 0, LAMP = 1, ORCHARD = 2, PROP = 3;
    /** Earthworks per sample: the largest cut or fill (blocks) within 6 samples; 99 on bridges, boardwalks, tunnels. */
    public byte[] earth;

    /**
     * A post beside the road at (x, z). toRoad: horizontal direction from the post to the road (its arm or main sign
     * goes that way); along: direction along the road toward the destination (the welcome sign faces it).
     * SIGN: front1 destination, front2 distance, back this village. Uses the post column and its toRoad/along neighbours.
     * PROP: (x, z) is the template's anchor, front1 the prop's name (paint.Props), toRoad the direction its local +z points to.
     */
    public record Decor(int x, int z, float y, byte type, net.minecraft.core.Direction toRoad, net.minecraft.core.Direction along,
                        String front1, String front2, String back) {
        public long chunk() {
            return ChunkPos.pack(x >> 4, z >> 4);
        }
    }

    public static final byte STONE_WALL = 0, FENCE = 1, HEDGE = 2;

    /** A countryside wall or fence beside the road from sample s0 to s1; side +1 right, -1 left (of a to b), 0 both. */
    public record Run(int s0, int s1, byte side, byte type) {}

    public final java.util.List<Run> runs = new java.util.ArrayList<>();
    /** Wheat fields centred on this road (before the cross-road spacing check, ChunkMask.resolveFields). */
    public final java.util.List<Field> fields = new java.util.ArrayList<>();
    private final Long2ObjectOpenHashMap<int[]> bins = new Long2ObjectOpenHashMap<>();

    public EdgePlan(Edge edge, double[] x, double[] z, float[] y, float[] hw, byte[] kind, byte[] wood, long routeNanos) {
        this.edge = edge;
        this.x = x;
        this.z = z;
        this.y = y;
        this.hw = hw;
        this.kind = kind;
        this.wood = wood;
        this.routeNanos = routeNanos;
        int n = x.length;
        this.runLen = new short[n];
        this.runPos = new short[n];
        this.runAt = new short[n];
        for (int i = 0; i < n; ) {
            int j = i;
            while (j + 1 < n && kind[j + 1] == kind[i]) j++;
            for (int k = i; k <= j; k++) {
                runLen[k] = (short) Math.min(Short.MAX_VALUE, j - i + 1);
                runPos[k] = (short) Math.min(k - i, j - k);
                runAt[k] = (short) Math.min(Short.MAX_VALUE, k - i);
            }
            i = j + 1;
        }
        Long2ObjectOpenHashMap<IntArrayList> tmp = new Long2ObjectOpenHashMap<>();
        for (int i = 0; i + 1 < x.length; i++) {
            float r = Math.max(hw[i], hw[i + 1]) + REACH + 1;
            int cx0 = (int) Math.floor((Math.min(x[i], x[i + 1]) - r)) >> 4, cx1 = (int) Math.floor((Math.max(x[i], x[i + 1]) + r)) >> 4;
            int cz0 = (int) Math.floor((Math.min(z[i], z[i + 1]) - r)) >> 4, cz1 = (int) Math.floor((Math.max(z[i], z[i + 1]) + r)) >> 4;
            for (int cx = cx0; cx <= cx1; cx++)
                for (int cz = cz0; cz <= cz1; cz++)
                    tmp.computeIfAbsent(ChunkPos.pack(cx, cz), k -> new IntArrayList()).add(i);
        }
        tmp.forEach((k, v) -> bins.put((long) k, v.toIntArray()));
    }

    public int length() {
        return x.length;
    }

    public int[] segmentsIn(long chunk) {
        return bins.get(chunk);
    }

    public boolean touches(long chunk) {
        return bins.containsKey(chunk);
    }
}
