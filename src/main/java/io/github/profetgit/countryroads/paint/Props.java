package io.github.profetgit.countryroads.paint;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.profetgit.countryroads.CountryRoads;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * The roadside prop templates (data/countryroads/props/*.json, written by dev/props/export.py): a cell list in a local
 * frame (x along the road, +z toward the road for front "road", away from it for "away", y 0 = the floor a player
 * stands on, y below 0 replaces ground), a palette with "@main" standing for the biome's wood, containers that get a
 * loot table and cushions. A data pack may replace any of the files (see {@link #reload}).
 */
public final class Props {
    private Props() {}

    public static final int LOST_CART = 0, MILESTONE = 1, STASH = 2, SHRINE = 3, BENCH = 4, HAY_CART = 5, HAY_BALES = 6;
    public static final String[] NAMES = {"lost_cart", "milestone", "milestone_stash", "wayside_shrine", "bench", "hay_cart", "hay_bales"};
    static final String[] WOOD_NAMES = {"spruce", "oak", "mangrove", "dark_oak", "jungle"};

    public record Cell(int x, int y, int z, int pal) {}

    public record Loot(int x, int y, int z, String table) {}

    public record Ent(String type, int x, float y, int z, DyeColor color, Direction facing) {}

    public static final class Prop {
        public final int id;
        public final String name;
        public final boolean away;
        public final String[] palette;
        public final Cell[] cells;
        public final Loot[] loot;
        public final Ent[] entities;
        /** Extents of all cells and entities (the footprint), and of the cells at y >= 0. */
        public final int minX, maxX, minZ, maxZ, aboveMinX, aboveMaxX, aboveMinZ, aboveMaxZ, height;
        /** Distance (blocks) from the anchor to the road-nearest above-ground cell along the road axis. */
        public final int zNear;
        private final ConcurrentHashMap<Integer, BlockState[]> states = new ConcurrentHashMap<>();

        Prop(int id, String name, boolean away, String[] palette, Cell[] cells, Loot[] loot, Ent[] entities) {
            this.id = id;
            this.name = name;
            this.away = away;
            this.palette = palette;
            this.cells = cells;
            this.loot = loot;
            this.entities = entities;
            int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
            int ax0 = Integer.MAX_VALUE, ax1 = Integer.MIN_VALUE, az0 = Integer.MAX_VALUE, az1 = Integer.MIN_VALUE, h = 0;
            for (Cell c : cells) {
                x0 = Math.min(x0, c.x());
                x1 = Math.max(x1, c.x());
                z0 = Math.min(z0, c.z());
                z1 = Math.max(z1, c.z());
                if (c.y() >= 0) {
                    ax0 = Math.min(ax0, c.x());
                    ax1 = Math.max(ax1, c.x());
                    az0 = Math.min(az0, c.z());
                    az1 = Math.max(az1, c.z());
                    h = Math.max(h, c.y() + 1);
                }
            }
            for (Ent e : entities) {
                x0 = Math.min(x0, e.x());
                x1 = Math.max(x1, e.x());
                z0 = Math.min(z0, e.z());
                z1 = Math.max(z1, e.z());
                ax0 = Math.min(ax0, e.x());
                ax1 = Math.max(ax1, e.x());
                az0 = Math.min(az0, e.z());
                az1 = Math.max(az1, e.z());
                h = Math.max(h, (int) Math.ceil(e.y()) + 1);
            }
            if (ax0 == Integer.MAX_VALUE) {
                ax0 = ax1 = az0 = az1 = 0;
            }
            minX = x0;
            maxX = x1;
            minZ = z0;
            maxZ = z1;
            aboveMinX = ax0;
            aboveMaxX = ax1;
            aboveMinZ = az0;
            aboveMaxZ = az1;
            height = h;
            zNear = away ? -az0 : az1;
        }

        public BlockState[] states(int wood) {
            return states.computeIfAbsent(wood, w -> {
                String name = WOOD_NAMES[Math.clamp(w, 0, WOOD_NAMES.length - 1)];
                BlockState[] out = new BlockState[palette.length];
                for (int i = 0; i < out.length; i++) out[i] = parse(palette[i].replace("@main", name));
                return out;
            });
        }

        public boolean isPlant(int wood, Cell c) {
            return Props.isPlant(states(wood)[c.pal()]);
        }
    }

    /** One immutable set of props (null = switched off or unreadable) and where each came from; swapped whole. */
    private record Table(Prop[] props, String[] source) {}

    private static final int MAX_CELLS = 4096, MIN_Y = -16, MAX_Y = 32;
    private static final Table BUILTIN = builtin();
    private static volatile Table table = BUILTIN;

    private static Table builtin() {
        Prop[] all = new Prop[NAMES.length];
        String[] src = new String[NAMES.length];
        for (int i = 0; i < NAMES.length; i++) {
            src[i] = "jar";
            try (var in = Props.class.getResourceAsStream("/data/countryroads/props/" + NAMES[i] + ".json")) {
                all[i] = parseProp(i, NAMES[i], JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject(), false);
            } catch (Exception e) {
                src[i] = "none";
                CountryRoads.LOG.error("Country Roads: the built-in prop {} could not be read", NAMES[i], e);
            }
        }
        return new Table(all, src);
    }

    /** The prop, or null when it is switched off ("blocks": []) or unreadable. Read it once per job: a /reload swaps the table. */
    public static Prop get(int id) {
        return table.props[id];
    }

    public static Prop byName(String name) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return table.props[i];
        return null;
    }

    /** "name=source" per prop, for the dev checks. */
    public static String sources() {
        Table t = table;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < NAMES.length; i++) sb.append(i == 0 ? "" : " ").append(NAMES[i]).append('=').append(t.props[i] == null ? "off" : t.source[i]);
        return sb.toString();
    }

    /** Back to the props in the jar (server stopped), so the next world starts clean. */
    public static void reset() {
        table = BUILTIN;
    }

    /**
     * Reads data/countryroads/props/<name>.json through the server's resource manager (the top pack wins), at server start
     * and after /reload. Each file stands alone: a file that cannot be used is named in one warning and the built-in prop
     * stays; "blocks": [] switches the prop off.
     */
    public static void reload(ResourceManager rm) {
        Prop[] all = new Prop[NAMES.length];
        String[] src = new String[NAMES.length];
        for (int i = 0; i < NAMES.length; i++) {
            Identifier id = Identifier.fromNamespaceAndPath(CountryRoads.ID, "props/" + NAMES[i] + ".json");
            all[i] = BUILTIN.props[i];
            src[i] = BUILTIN.source[i];
            try {
                var res = rm.getResource(id);
                if (res.isEmpty()) continue;
                String pack = res.get().sourcePackId();
                try (var in = res.get().openAsReader()) {
                    JsonObject o = JsonParser.parseReader(in).getAsJsonObject();
                    JsonElement bl = o.get("blocks");
                    if (bl != null && bl.isJsonArray() && bl.getAsJsonArray().isEmpty()) {
                        all[i] = null;
                        src[i] = pack;
                        continue;
                    }
                    all[i] = parseProp(i, NAMES[i], o, true);
                    src[i] = pack;
                } catch (Exception e) {
                    CountryRoads.LOG.warn("Country Roads: prop file {} from pack {} is not used ({}); the built-in {} stays", id, pack,
                        e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(), NAMES[i]);
                }
            } catch (Exception e) {
                CountryRoads.LOG.warn("Country Roads: prop file {} could not be opened ({}); the built-in {} stays", id, e.toString(), NAMES[i]);
            }
        }
        table = new Table(all, src);
    }

    private static Prop parseProp(int id, String name, JsonObject o, boolean strict) {
        JsonElement fr = o.get("front");
        String front = fr == null ? "road" : fr.getAsString();
        if (strict && !front.equals("road") && !front.equals("away")) throw new IllegalArgumentException("\"front\" must be \"road\" or \"away\"");
        JsonArray pal = o.getAsJsonArray("palette");
        JsonArray blocks = o.getAsJsonArray("blocks");
        if (pal == null || blocks == null) throw new IllegalArgumentException("\"palette\" and \"blocks\" are needed");
        String[] palette = new String[pal.size()];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = pal.get(i).getAsString();
            if (strict) for (String w : WOOD_NAMES) parse(palette[i].replace("@main", w), true);
        }
        if (strict && blocks.size() > MAX_CELLS) throw new IllegalArgumentException("more than " + MAX_CELLS + " blocks");
        List<Cell> cells = new ArrayList<>();
        for (JsonElement e : blocks) {
            JsonArray a = e.getAsJsonArray();
            Cell c = new Cell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt(), a.get(3).getAsInt());
            if (strict && (c.pal() < 0 || c.pal() >= palette.length)) throw new IllegalArgumentException("palette index " + c.pal() + " is out of range");
            if (strict && (c.y() < MIN_Y || c.y() >= MAX_Y)) throw new IllegalArgumentException("a block at height " + c.y() + " is outside " + MIN_Y + ".." + (MAX_Y - 1));
            cells.add(c);
        }
        cells.sort(Comparator.comparingInt(Cell::y));
        List<Loot> loot = new ArrayList<>();
        JsonArray la = o.getAsJsonArray("loot");
        if (la != null)
            for (JsonElement e : la) {
                JsonObject l = e.getAsJsonObject();
                String table = l.get("table").getAsString();
                if (strict && Identifier.tryParse(table) == null) throw new IllegalArgumentException("bad loot table id " + table);
                loot.add(new Loot(l.get("x").getAsInt(), l.get("y").getAsInt(), l.get("z").getAsInt(), table));
            }
        List<Ent> ents = new ArrayList<>();
        JsonArray ea = o.getAsJsonArray("entities");
        if (ea != null)
            for (JsonElement e : ea) {
                JsonObject l = e.getAsJsonObject();
                DyeColor color = DyeColor.byName(l.get("color").getAsString(), DyeColor.WHITE);
                Direction facing = Direction.byName(l.get("facing").getAsString());
                ents.add(new Ent(l.get("type").getAsString(), l.get("x").getAsInt(), l.get("y").getAsFloat(), l.get("z").getAsInt(), color,
                    facing == null || facing.getAxis().isVertical() ? Direction.SOUTH : facing));
            }
        Prop p = new Prop(id, name, "away".equals(front), palette, cells.toArray(new Cell[0]), loot.toArray(new Loot[0]), ents.toArray(new Ent[0]));
        if (strict && (p.maxX - p.minX > 15 || p.maxZ - p.minZ > 15))
            throw new IllegalArgumentException("too big: " + (p.maxX - p.minX + 1) + "x" + (p.maxZ - p.minZ + 1) + " blocks wide, 16x16 is the most");
        return p;
    }

    /** "minecraft:block[prop=value,...]" as a state; an unknown block or property is logged and becomes air / is ignored. */
    static BlockState parse(String s) {
        return parse(s, false);
    }

    private static BlockState parse(String s, boolean strict) {
        String id = s, props = "";
        int br = s.indexOf('[');
        if (br >= 0) {
            id = s.substring(0, br);
            props = s.substring(br + 1, s.length() - 1);
        }
        Identifier key = Identifier.tryParse(id);
        if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) {
            if (strict) throw new IllegalArgumentException("unknown block " + s);
            CountryRoads.LOG.error("Country Roads: unknown block {} in a prop template", s);
            return Blocks.AIR.defaultBlockState();
        }
        Block block = BuiltInRegistries.BLOCK.getValue(key);
        BlockState state = block.defaultBlockState();
        StateDefinition<Block, BlockState> def = block.getStateDefinition();
        if (!props.isEmpty())
            for (String kv : props.split(",")) {
                String[] p = kv.split("=", 2);
                Property<?> prop = def.getProperty(p[0]);
                if (prop == null || p.length < 2) {
                    if (strict) throw new IllegalArgumentException("unknown property " + kv + " in " + s);
                    CountryRoads.LOG.error("Country Roads: unknown property {} in a prop template ({})", kv, s);
                    continue;
                }
                state = with(state, prop, p[1], strict);
            }
        return state;
    }

    private static <T extends Comparable<T>> BlockState with(BlockState state, Property<T> p, String v, boolean strict) {
        return p.getValue(v).map(val -> state.setValue(p, val)).orElseGet(() -> {
            if (strict) throw new IllegalArgumentException("bad value " + v + " for " + p.getName());
            CountryRoads.LOG.error("Country Roads: bad value {} for {} in a prop template", v, p.getName());
            return state;
        });
    }

    /** Plants a template may carry: placed only on soil that can hold them. */
    public static boolean isPlant(BlockState s) {
        return s.is(BlockTags.SMALL_FLOWERS) || s.is(Blocks.SHORT_GRASS) || s.is(Blocks.FERN) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.LARGE_FERN)
            || s.is(Blocks.DEAD_BUSH) || s.is(Blocks.BUSH);
    }

    /** The rotation that turns local +z (south) to run toward dir. */
    public static Rotation rotation(Direction dir) {
        return switch (dir) {
            case WEST -> Rotation.CLOCKWISE_90;
            case NORTH -> Rotation.CLOCKWISE_180;
            case EAST -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    /** Local x rotated, as an offset from the anchor. */
    public static int rx(Rotation r, int x, int z) {
        return switch (r) {
            case CLOCKWISE_90 -> -z;
            case CLOCKWISE_180 -> -x;
            case COUNTERCLOCKWISE_90 -> z;
            default -> x;
        };
    }

    public static int rz(Rotation r, int x, int z) {
        return switch (r) {
            case CLOCKWISE_90 -> x;
            case CLOCKWISE_180 -> -z;
            case COUNTERCLOCKWISE_90 -> -x;
            default -> z;
        };
    }

    /** Whether the prop's whole footprint (every cell and entity) stays inside the anchor's chunk. */
    public static boolean fitsChunk(Prop p, int ax, int az, Direction dir) {
        Rotation r = rotation(dir);
        int cx = ax >> 4, cz = az >> 4;
        for (int i = 0; i < 4; i++) {
            int lx = (i & 1) == 0 ? p.minX : p.maxX, lz = (i & 2) == 0 ? p.minZ : p.maxZ;
            int wx = ax + rx(r, lx, lz), wz = az + rz(r, lx, lz);
            if (wx >> 4 != cx || wz >> 4 != cz) return false;
        }
        return true;
    }
}
