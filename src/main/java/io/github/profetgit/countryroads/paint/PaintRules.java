package io.github.profetgit.countryroads.paint;

import io.github.profetgit.countryroads.retro.Retrofit;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.InfestedBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Block classification shared by the painter and the checks. */
public final class PaintRules {
    private PaintRules() {}

    /** Only with a railway mod (Village Railways): vanilla mineshaft rails in a road cut are still cleared, as before. */
    static final boolean RAILWAYS = io.github.profetgit.countryroads.CountryRoads.modLoaded.test("village_railways")
        || Boolean.getBoolean("countryroads.keepRails");
    public static final java.util.concurrent.atomic.AtomicLong RAIL_SKIPS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.Set<Long> RAIL_COLUMNS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * A rail, the block under one, or a solid block laid straight over one (another mod's railway laid before the painter runs) is never written: a road
     * crossing a line becomes a level crossing. True means skip the write.
     */
    static boolean keepsRail(Canvas canvas, net.minecraft.core.BlockPos pos, BlockState state) {
        if (!RAILWAYS) return false;
        BlockState old = canvas.get(pos);
        if (old == state || state.is(BlockTags.RAILS)) return false;
        if (!old.is(BlockTags.RAILS) && !canvas.get(pos.above()).is(BlockTags.RAILS)
            && (state.isAir() || !canvas.get(pos.below()).is(BlockTags.RAILS))) return false;
        RAIL_SKIPS.incrementAndGet();
        if (RAIL_COLUMNS.size() < 400 && RAIL_COLUMNS.add(((long) pos.getX() << 32) ^ (pos.getZ() & 0xFFFFFFFFL)))
            io.github.profetgit.countryroads.CountryRoads.LOG.info("CR-RAIL kept " + pos.toShortString() + " " + old + " (wanted " + state + ")");
        return true;
    }

    public static int railColumns() {
        return RAIL_COLUMNS.size();
    }

    public static boolean solid(BlockState s) {
        return !s.isAir() && s.isSolid() && !stalk(s);
    }

    /**
     * Plants that grow as a stack of blocks (bamboo, cactus, sugar cane). They are not ground: read as ground, the top of a
     * stalk got a bank's grass top, which floated on the bamboo once seen from the road (user, Tectonic bamboo jungle).
     */
    public static boolean stalk(BlockState s) {
        return s.is(Blocks.BAMBOO) || s.is(Blocks.BAMBOO_SAPLING) || s.is(Blocks.CACTUS) || s.is(Blocks.CACTUS_FLOWER) || s.is(Blocks.SUGAR_CANE);
    }

    public static boolean connects(BlockState s) {
        return s.is(BlockTags.FENCES) || s.is(BlockTags.WALLS) || s.is(BlockTags.STAIRS) || s.is(BlockTags.FENCE_GATES) || s.is(Blocks.LANTERN);
    }

    /** Ground itself: solid, not a fluid, not a tree or huge mushroom. */
    public static boolean terrain(BlockState s) {
        return !s.isAir() && s.getFluidState().isEmpty() && s.isSolid() && !stalk(s) && !s.is(BlockTags.LEAVES) && !s.is(BlockTags.LOGS)
            && !s.is(Blocks.MUSHROOM_STEM) && !s.is(Blocks.BROWN_MUSHROOM_BLOCK) && !s.is(Blocks.RED_MUSHROOM_BLOCK);
    }

    /** Dev: -Dcountryroads.countTops=true counts the natural blocks surfaceOf turned into grass, for check's CR-GRASSED line. */
    private static final boolean COUNT_TOPS = Boolean.getBoolean("countryroads.countTops");
    private static final java.util.Map<String, java.util.concurrent.atomic.LongAdder> GRASSED = new java.util.concurrent.ConcurrentHashMap<>();

    public static String grassed() {
        if (!COUNT_TOPS) return null;
        StringBuilder out = new StringBuilder();
        long total = 0;
        for (var e : GRASSED.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum())).toList()) {
            total += e.getValue().sum();
            out.append(' ').append(e.getKey()).append('=').append(e.getValue().sum());
        }
        return "CR-GRASSED total=" + total + out;
    }

    /** The block a bank or embankment gets on top: the column's natural surface, grass for exposed dirt. */
    static BlockState surfaceOf(BlockState natural) {
        BlockState top = topOf(natural);
        if (COUNT_TOPS && top.is(Blocks.GRASS_BLOCK) && !natural.is(Blocks.GRASS_BLOCK))
            GRASSED.computeIfAbsent(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(natural.getBlock()).toString(),
                k -> new java.util.concurrent.atomic.LongAdder()).increment();
        return top;
    }

    private static BlockState topOf(BlockState natural) {
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState();
        if (natural.is(Blocks.DIRT) || natural.is(Blocks.DIRT_PATH) || natural.is(Blocks.ROOTED_DIRT) || natural.is(Blocks.FARMLAND))
            return grass;
        if (natural.is(Blocks.STONE) || natural.is(Blocks.DEEPSLATE) || natural.is(Blocks.GRAVEL) || natural.is(Blocks.SAND)
            || natural.is(Blocks.RED_SAND) || natural.is(Blocks.SNOW_BLOCK) || natural.is(Blocks.GRASS_BLOCK) || natural.is(Blocks.PODZOL)
            || natural.is(Blocks.MYCELIUM) || natural.is(Blocks.MUD) || natural.is(Blocks.TERRACOTTA) || natural.is(Blocks.MOSS_BLOCK))
            return natural;
        // any other whole block of natural ground stays itself, so banded, rocky and modded ground need no list
        if (!terrain(natural) || !natural.canOcclude() || !natural.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
            || natural.hasBlockEntity() || natural.is(Blocks.CLAY) || natural.is(Blocks.PUMPKIN) || natural.is(Blocks.MELON) || natural.is(Blocks.MAGMA_BLOCK)
            || Retrofit.isCrafted(natural))
            return grass;
        // never copy an ore or a silverfish block up onto a bank: the stone it sits in instead
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(natural.getBlock()).getPath();
        if (natural.getBlock() instanceof InfestedBlock || id.endsWith("_ore") || id.startsWith("raw_"))
            return (id.contains("deepslate") ? Blocks.DEEPSLATE : Blocks.STONE).defaultBlockState();
        return natural;
    }

    /** A seed for a block position (loot table seeds, placement noise). */
    public static long mixPos(int x, int y, int z) {
        long h = x * 0x2545F4914F6CDD1DL ^ y * 0x517CC1B727220A95L ^ z * 0x9E3779B97F4A7C15L;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        return h ^ (h >>> 29);
    }
}
