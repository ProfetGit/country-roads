package io.github.profetgit.countryroads.world;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.StructureTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

/**
 * Predicts where villages generate, without generating chunks, by replaying ChunkGenerator.createStructures for the
 * structure sets that contain a village. Thread-safe; results are memoised per candidate chunk.
 */
public final class VillageOracle {
    /** destination: a structure in #countryroads:destinations (revision 4 on), the far end of one branch road, never a village. */
    public record Village(Identifier structure, ChunkPos chunk, BlockPos pos, boolean destination) {
        public Village(Identifier structure, ChunkPos chunk, BlockPos pos) {
            this(structure, chunk, pos, false);
        }

        public long key() {
            return destination ? ~chunk.pack() : chunk.pack();
        }
    }

    /** Piece boxes of a generated village; streets are the jigsaw pieces whose template path has "/streets/". */
    public record Footprint(List<BoundingBox> pieces, List<BoundingBox> streets, StreetBands bands, List<BoundingBox> others,
                            List<List<int[]>> doorWalks, it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap doorCols) {
        /** A column straight out in front of a door of a village without streets (where its road docks). */
        public boolean onDoorWalk(int x, int z) {
            return doorCols.containsKey(StreetBands.pack(x, z));
        }

        /** The floor (block under the door) of the door walk through this column; Integer.MIN_VALUE off the walks. */
        public int doorFloor(int x, int z) {
            return doorCols.getOrDefault(StreetBands.pack(x, z), Integer.MIN_VALUE);
        }

        public boolean contains(int x, int z, int inflate) {
            for (BoundingBox b : pieces)
                if (x >= b.minX() - inflate && x <= b.maxX() + inflate && z >= b.minZ() - inflate && z <= b.maxZ() + inflate) return true;
            return false;
        }

        /** Inside a house, farm, well or other non-street piece box (street and terminator boxes do not count). */
        public boolean inOther(int x, int z, int inflate) {
            for (BoundingBox b : others)
                if (x >= b.minX() - inflate && x <= b.maxX() + inflate && z >= b.minZ() - inflate && z <= b.maxZ() + inflate) return true;
            return false;
        }
    }

    /** Modded villages not in #minecraft:village; resolved only when present. */
    public static final Set<String> KNOWN_MODDED = Set.of(
        "ctov:village_plains", "ctov:village_desert", "ctov:village_savanna", "ctov:village_snowy", "ctov:village_taiga",
        "towns_and_towers:village_badlands", "towns_and_towers:village_jungle", "towns_and_towers:village_swamp");

    /** Towns whose id does not say village or town (revision 3 on); a bare "city" rule would take Repurposed Structures' ruined cities. */
    public static final Set<String> KNOWN_TOWNS = Set.of("cobbletowns:cherrygrove_city");

    private final ServerLevel level;
    private final Set<String> extraIds;
    private final boolean destinations;
    private final int revision = io.github.profetgit.countryroads.Config.world().revision;
    private final ChunkGenerator generator;
    private final ChunkGeneratorStructureState state;
    private final RandomState randomState;
    private final List<Holder<StructureSet>> sets;
    private final ThreadLocal<Climate.Sampler> sampler;
    private final ConcurrentHashMap<Long, Optional<Village>>[] memo;

    @SuppressWarnings("unchecked")
    public VillageOracle(ServerLevel level, Set<String> extraIds) {
        this(level, extraIds, false);
    }

    /** destinations: predicts the structures of #countryroads:destinations instead of villages. */
    public VillageOracle(ServerLevel level, Set<String> extraIds, boolean destinations) {
        this.level = level;
        this.extraIds = Set.copyOf(extraIds);
        this.destinations = destinations;
        this.generator = level.getChunkSource().getGenerator();
        this.state = level.getChunkSource().getGeneratorState();
        this.randomState = level.getChunkSource().randomState();
        this.sets = state.possibleStructureSets().stream()
            .filter(set -> set.value().structures().stream().anyMatch(e -> destinations ? isDestination(e.structure(), extraIds, revision) : isVillage(e.structure(), extraIds, revision)))
            .toList();
        this.sampler = ThreadLocal.withInitial(() -> GenCompat.sampler(randomState));
        this.memo = new ConcurrentHashMap[sets.size()];
        for (int i = 0; i < memo.length; i++) memo[i] = new ConcurrentHashMap<>();
    }

    /** Structures that are always villages (revision 3 on), and never villages (wins over everything); both shipped empty for packs to fill. */
    static final TagKey<Structure> VILLAGES = TagKey.create(Registries.STRUCTURE, Identifier.fromNamespaceAndPath("countryroads", "villages"));
    static final TagKey<Structure> NOT_VILLAGES = TagKey.create(Registries.STRUCTURE, Identifier.fromNamespaceAndPath("countryroads", "not_villages"));
    /** Structures that get one branch road from the nearest village (revision 4 on); shipped empty for packs to fill. */
    static final TagKey<Structure> DESTINATIONS = TagKey.create(Registries.STRUCTURE, Identifier.fromNamespaceAndPath("countryroads", "destinations"));

    /** A tagged destination that is not a village and not built underground (a road could only end on the ground above it). */
    public static boolean isDestination(Holder<Structure> s, Set<String> extraIds, int revision) {
        return revision >= 4 && s.is(DESTINATIONS) && !isVillage(s, extraIds, revision)
            && s.value().step() != GenerationStep.Decoration.UNDERGROUND_STRUCTURES;
    }

    public static boolean isVillage(Holder<Structure> s, Set<String> extraIds, int revision) {
        if (revision >= 3) {
            if (s.is(NOT_VILLAGES)) return false;
            if (s.is(VILLAGES)) return true;
            boolean listed = s.is(StructureTags.VILLAGE) || s.unwrapKey().map(k -> KNOWN_MODDED.contains(k.identifier().toString()) || KNOWN_TOWNS.contains(k.identifier().toString()) || extraIds.contains(k.identifier().toString())).orElse(false);
            // Towns and Towers villages use fluid_springs, an ocean one underground_decoration: only the underground structure step is rejected
            if (listed) return s.value().step() != GenerationStep.Decoration.UNDERGROUND_STRUCTURES;
            return nameRule(s) && s.value().step() == GenerationStep.Decoration.SURFACE_STRUCTURES;
        }
        if (s.is(StructureTags.VILLAGE)) return true;
        return s.unwrapKey().map(k -> {
            String id = k.identifier().toString();
            return KNOWN_MODDED.contains(id) || extraIds.contains(id);
        }).orElse(false);
    }

    /** A surface-step structure of any type (mods use their own) whose name says village or town (its id path, not the mod's name), unless it says ruin, remnant, abandoned or hall. */
    static boolean nameRule(Holder<Structure> s) {
        return s.unwrapKey().map(k -> {
            String path = k.identifier().getPath();
            // "villager" is not "village": Moog's Voyager Structures' mvs:villager_statue is a statue, not a place to walk to
            return (path.replace("villager", "").contains("village") || path.contains("town"))
                && !(path.contains("ruin") || path.contains("remnant") || path.contains("abandon") || path.contains("hall"));
        }).orElse(false);
    }

    /** Further above the ground than this, a start is a floating structure (Integrated Villages' airship villages): nobody walks to it. */
    public static final int ALOFT = 30;

    /** A structure start well above the surface at its own x/z. */
    public static boolean aloft(ServerLevel level, ChunkGenerator generator, RandomState randomState, BlockPos pos) {
        int ground = FastHeights.with(() -> generator.getBaseHeight(pos.getX(), pos.getZ(), net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, level, randomState));
        return pos.getY() > ground + ALOFT;
    }

    public int revision() {
        return revision;
    }

    public int setCount() {
        return sets.size();
    }

    public List<String> setNames() {
        return sets.stream().map(s -> s.unwrapKey().map(k -> k.identifier().toString()).orElse("?")).toList();
    }

    /** Placement checks of one find() (villages, and StructureOracle's) run here in parallel (each is a pure function of seed and chunk); they never wait on a plan. */
    static final java.util.concurrent.ExecutorService SCAN = io.github.profetgit.countryroads.plan.Workers.pool(
        io.github.profetgit.countryroads.plan.Workers.scanners(), io.github.profetgit.countryroads.plan.Workers.factory("CountryRoads-scan"));

    /** Villages whose start chunk lies in [minCx..maxCx] x [minCz..maxCz], sorted by chunk. */
    public List<Village> find(int minCx, int minCz, int maxCx, int maxCz) {
        List<int[]> candidates = new ArrayList<>();
        for (int i = 0; i < sets.size(); i++) {
            StructurePlacement placement = sets.get(i).value().placement();
            if (placement instanceof RandomSpreadStructurePlacement spread) {
                int sp = spread.spacing();
                for (int gx = Math.floorDiv(minCx, sp); gx <= Math.floorDiv(maxCx, sp); gx++) {
                    for (int gz = Math.floorDiv(minCz, sp); gz <= Math.floorDiv(maxCz, sp); gz++) {
                        ChunkPos c = spread.getPotentialStructureChunk(state.getLevelSeed(), gx * sp, gz * sp);
                        if (c.x() < minCx || c.x() > maxCx || c.z() < minCz || c.z() > maxCz) continue;
                        candidates.add(new int[]{i, c.x(), c.z()});
                    }
                }
            } else {
                for (int cx = minCx; cx <= maxCx; cx++)
                    for (int cz = minCz; cz <= maxCz; cz++)
                        if (placement.isStructureChunk(state, cx, cz)) candidates.add(new int[]{i, cx, cz});
            }
        }
        List<java.util.concurrent.CompletableFuture<?>> jobs = new ArrayList<>();
        int[] local = null;
        for (int[] k : candidates) {
            if (memo[k[0]].containsKey(ChunkPos.pack(k[1], k[2]))) continue;
            if (local == null) {
                local = k;
                continue;
            }
            jobs.add(java.util.concurrent.CompletableFuture.runAsync(() -> at(k[0], new ChunkPos(k[1], k[2])), SCAN));
        }
        if (local != null) at(local[0], new ChunkPos(local[1], local[2]));
        for (var j : jobs) j.join();
        List<Village> out = new ArrayList<>();
        for (int[] k : candidates) at(k[0], new ChunkPos(k[1], k[2])).ifPresent(out::add);
        out.sort(Comparator.comparingInt((Village v) -> v.chunk().x()).thenComparingInt(v -> v.chunk().z()));
        return out;
    }

    /** The village predicted in this start chunk, only if some find() already worked it out (never computes). */
    public Village known(ChunkPos c) {
        for (var m : memo) {
            Optional<Village> v = m.get(c.pack());
            if (v != null && v.isPresent()) return v.get();
        }
        return null;
    }

    private final ConcurrentHashMap<Long, Footprint> footprints = new ConcurrentHashMap<>();

    /**
     * Jigsaw piece generation reads StructureTemplate palettes whose block cache is a plain HashMap. Our planner
     * threads take turns, and a ConcurrentModificationException from a vanilla worldgen thread racing us is retried.
     */
    public static final Object JIGSAW = new Object();
    /** Set by StructurePaletteMixin: palette caches are concurrent, so planners need not take turns (under Terralith + Tectonic one village took ~20 s inside the lock while every other planner waited). */
    public static volatile boolean concurrentPalettes;

    public static <T> T jigsaw(java.util.function.Supplier<T> work) {
        RuntimeException last = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                if (concurrentPalettes) return FastHeights.with(work);
                synchronized (JIGSAW) {
                    return FastHeights.with(work);
                }
            } catch (java.util.ConcurrentModificationException e) {
                last = e;
                Thread.onSpinWait();
            }
        }
        throw last;
    }

    /** The village's pieces, generated the way Structure.generate does (deterministic, no chunk access). */
    public Footprint footprint(Village v) {
        return footprints.computeIfAbsent(v.key(), k -> {
            List<BoundingBox> pieces = new ArrayList<>();
            List<BoundingBox> streets = new ArrayList<>();
            List<PoolElementStructurePiece> bandPieces = new ArrayList<>();
            List<BoundingBox> others = new ArrayList<>();
            List<PoolElementStructurePiece> allPieces = new ArrayList<>();
            var holder = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE).get(v.structure());
            if (holder.isPresent()) {
                Structure structure = holder.get().value();
                var ctx = GenCompat.context(level, generator, sampler.get(), randomState, state.getLevelSeed(), v.chunk(), structure.biomes()::contains);
                List<StructurePiece> built = BrokenStructures.run(holder.get(),
                    () -> jigsaw(() -> { TestFail.check(holder.get()); return structure.findValidGenerationPoint(ctx).map(stub -> io.github.profetgit.countryroads.world.GenCompat.pieces(stub.getPiecesBuilder())).orElse(List.of()); }), List.of());
                for (StructurePiece p : built) {
                    pieces.add(p.getBoundingBox());
                    if (p instanceof PoolElementStructurePiece pe) {
                        allPieces.add(pe);
                        String el = pe.getElement().toString();
                        boolean street = isStreet(pe, el, revision);
                        if (street) streets.add(p.getBoundingBox());
                        if (street || el.contains("/terminators/")) bandPieces.add(pe);
                        else others.add(p.getBoundingBox());
                    } else others.add(p.getBoundingBox());
                }
            }
            if (pieces.isEmpty()) pieces.add(new BoundingBox(v.pos().getX() - 8, 0, v.pos().getZ() - 8, v.pos().getX() + 8, 0, v.pos().getZ() + 8));
            StreetBands bands = holder.isEmpty() ? StreetBands.EMPTY : BrokenStructures.run(holder.get(), () -> jigsaw(() -> StreetBands.of(GenCompat.templates(level), bandPieces)), StreetBands.EMPTY);
            List<List<int[]>> walks = bands.isEmpty() && holder.isPresent() ? BrokenStructures.run(holder.get(), () -> jigsaw(() -> DoorWalks.of(GenCompat.templates(level), allPieces, pieces)), List.<List<int[]>>of()) : List.of();
            var doorCols = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
            for (List<int[]> w : walks) for (int[] c : w) doorCols.put(StreetBands.pack(c[0], c[1]), c[2]);
            return new Footprint(List.copyOf(pieces), List.copyOf(streets), bands, List.copyOf(others), walks, doorCols);
        });
    }

    /**
     * Vanilla, Towns and Towers and Repurposed Structures keep street templates under "/streets/"; Dungeons and Taverns
     * names them "birch_curve", "dappled_village_path3". All of them run streets through a processor list named for
     * streets (minecraft:street_plains, kaisyn:village/street_romanian, nova_structures:street_birch).
     */
    public static boolean isStreet(PoolElementStructurePiece pe, String element) {
        if (element.contains("/streets/")) return true;
        if (element.contains("/terminators/")) return false;
        if (!(pe.getElement() instanceof net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement single)) return false;
        return ((io.github.profetgit.countryroads.mixin.SinglePoolElementAccessor) single).countryroads$processors().unwrapKey()
            .map(k -> k.identifier().getPath().contains("street")).orElse(false);
    }

    /** Luki's Grand Capitals names its streets road/path_N, main_road and town_road, with no processor list. */
    static final java.util.regex.Pattern LUKI_STREET = java.util.regex.Pattern.compile(
        "revampedvillages:[a-z]+/(?:road/path_\\d+|main_road|town_road)(?![a-z_/])");

    private static final java.util.regex.Pattern PATH_LEAF = java.util.regex.Pattern.compile(
        "(?:^|_)(?:path(?:_?\\d+|_large\\d*|_end\\d*|_corner|_tjunction|_xjunction|_tc)?|intersection\\d*)$");

    /** From revision 3: also Integrated Villages' street pieces, which sit in "/path/" pools beside its houses (path_house1, path_well): only the street-shaped names count. */
    public static boolean isStreet(PoolElementStructurePiece pe, String element, int revision) {
        if (isStreet(pe, element)) return true;
        if (revision >= 4 && LUKI_STREET.matcher(element).find()) return true;
        if (revision < 3) return false;
        int i = element.lastIndexOf("/path/");
        if (i < 0) return false;
        String leaf = element.substring(i + 6);
        int end = leaf.indexOf(']');
        if (end >= 0) leaf = leaf.substring(0, end);
        return leaf.indexOf('/') < 0 && PATH_LEAF.matcher(leaf).find();
    }

    private Optional<Village> at(int setIndex, ChunkPos c) {
        return memo[setIndex].computeIfAbsent(c.pack(), k -> compute(sets.get(setIndex).value(), c));
    }

    private Optional<Village> compute(StructureSet set, ChunkPos c) {
        if (!set.placement().isStructureChunk(state, c.x(), c.z())) return Optional.empty();
        List<StructureSet.StructureSelectionEntry> options = new ArrayList<>(set.structures());
        if (options.size() == 1) {
            Optional<Village> v = tryGenerate(set, options.getFirst(), c);
            return v == null ? Optional.empty() : v;
        }
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
        random.setLargeFeatureSeed(state.getLevelSeed(), c.x(), c.z());
        int total = 0;
        for (var o : options) total += o.weight();
        while (!options.isEmpty()) {
            int choice = random.nextInt(total);
            int index = 0;
            for (var o : options) {
                choice -= o.weight();
                if (choice < 0) break;
                index++;
            }
            var selected = options.get(index);
            Optional<Village> v = tryGenerate(set, selected, c);
            if (v != null) return v;
            options.remove(index);
            total -= selected.weight();
        }
        return Optional.empty();
    }

    /** null when this option fails (try the next); empty when a non-village structure wins the chunk. */
    private Optional<Village> tryGenerate(StructureSet set, StructureSet.StructureSelectionEntry entry, ChunkPos c) {
        if (io.github.profetgit.countryroads.compat.IntegratedVillages.cancels(entry.structure(), revision)) return null;
        if (BrokenStructures.is(entry.structure())) return Optional.empty();
        // revision 7: a start another mod cancels is an option that fails, like Integrated Villages' above
        if (revision >= 7 && !StartDry.reaches(level, generator, state, randomState, sampler.get(), set, entry, c)) return null;
        Structure structure = entry.structure().value();
        var ctx = GenCompat.context(level, generator, sampler.get(), randomState, state.getLevelSeed(), c, structure.biomes()::contains);
        var stub = BrokenStructures.run(entry.structure(), () -> FastHeights.with(() -> structure.findValidGenerationPoint(ctx)), Optional.<Structure.GenerationStub>empty());
        if (io.github.profetgit.countryroads.compat.ReTerraForged.ruled() && (stub.isPresent() || biomeNear(structure, c))) {
            // a fresh context: the first check used up its random numbers
            var again = GenCompat.context(level, generator, sampler.get(), randomState, state.getLevelSeed(), c, structure.biomes()::contains);
            stub = BrokenStructures.run(entry.structure(), () -> io.github.profetgit.countryroads.compat.ReTerraForged.asStructureGeneration(
                () -> structure.findValidGenerationPoint(again)), Optional.<Structure.GenerationStub>empty());
        }
        if (stub.isEmpty()) return BrokenStructures.is(entry.structure()) ? Optional.empty() : null;
        if (destinations ? !isDestination(entry.structure(), extraIds, revision) : !isVillage(entry.structure(), extraIds, revision)) return Optional.empty();
        if (revision >= 3 && aloft(level, generator, randomState, stub.get().position())) return Optional.empty();
        Identifier id = entry.structure().unwrapKey().map(k -> k.identifier()).orElse(Identifier.withDefaultNamespace("unknown"));
        if (revision >= 7 && OldChunks.missing(level, id.toString(), c)) return Optional.empty();
        return Optional.of(new Village(id, c, stub.get().position(), destinations));
    }

    /** A biome this structure accepts lies on the surface in or next to the chunk. */
    private boolean biomeNear(Structure structure, ChunkPos c) {
        TerrainSampler terrain = TerrainSampler.shared(level);
        for (int dx = -16; dx <= 32; dx += 24)
            for (int dz = -16; dz <= 32; dz += 24) {
                int x = (c.x() << 4) + dx, z = (c.z() << 4) + dz;
                TerrainSampler.Sample s = terrain.sampleSparse(x, z);
                if (structure.biomes().contains(terrain.biome(x, Math.max(s.ground(), s.water()), z))) return true;
            }
        return false;
    }
}
