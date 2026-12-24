package io.github.profetgit.countryroads.world;

import io.github.profetgit.countryroads.compat.BetterMineshafts;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;

/**
 * Predicts the other structures a road must keep out of (outposts, ruined portals, temples, igloos, huts, mansions,
 * modded surface structures, and mineshafts, whose badlands variant stands on the surface), the way VillageOracle
 * replays ChunkGenerator.createStructures for villages: same weighted pick, same findValidGenerationPoint, pieces from
 * the stub. A pure function of seed and position, so every chunk and every plan sees the same boxes.
 */
public final class StructureOracle {
    /**
     * A predicted structure: its piece boxes (the painter keeps off them), and those the router steers around (all of a
     * surface step structure's; from revision 8 the entrance of a Better Mineshafts one; else none).
     */
    public record Site(String id, List<BoundingBox> boxes, List<BoundingBox> avoid) {}

    private final ServerLevel level;
    private final ChunkGenerator generator;
    private final ChunkGeneratorStructureState state;
    private final RandomState randomState;
    private final List<Holder<StructureSet>> sets;
    private final ThreadLocal<Climate.Sampler> sampler;
    private final ConcurrentHashMap<Long, List<Site>>[] memo;

    @SuppressWarnings("unchecked")
    public StructureOracle(ServerLevel level, Set<String> villageExtras) {
        this.level = level;
        this.generator = level.getChunkSource().getGenerator();
        this.state = level.getChunkSource().getGeneratorState();
        this.randomState = level.getChunkSource().randomState();
        this.sets = state.possibleStructureSets().stream()
            .filter(set -> set.value().placement() instanceof RandomSpreadStructurePlacement)
            .filter(set -> set.value().structures().stream().anyMatch(e -> wanted(e.structure(), villageExtras, revision)))
            .toList();
        this.sampler = ThreadLocal.withInitial(() -> GenCompat.sampler(randomState));
        this.memo = new ConcurrentHashMap[sets.size()];
        for (int i = 0; i < memo.length; i++) memo[i] = new ConcurrentHashMap<>();
        this.extras = Set.copyOf(villageExtras);
    }

    private final Set<String> extras;
    private final int revision = io.github.profetgit.countryroads.Config.world().revision;

    static boolean surface(Holder<Structure> s) {
        return s.value().step() == GenerationStep.Decoration.SURFACE_STRUCTURES;
    }

    static boolean mineshaft(Holder<Structure> s) {
        return s.unwrapKey().map(k -> k.identifier().getPath().contains("mineshaft")).orElse(false);
    }

    static boolean wanted(Holder<Structure> s, Set<String> villageExtras, int revision) {
        return !VillageOracle.isVillage(s, villageExtras, revision) && (surface(s) || mineshaft(s));
    }

    public List<String> setNames() {
        return sets.stream().map(s -> s.unwrapKey().map(k -> k.identifier().toString()).orElse("?")).toList();
    }

    /** From revision 8 the router also steers around these entrances, though the structure is underground. */
    private boolean entrance(Holder<Structure> s) {
        return revision >= 8 && s.unwrapKey().map(k -> k.identifier().getNamespace().equals(BetterMineshafts.NAMESPACE)).orElse(false);
    }

    public List<Site> find(int minCx, int minCz, int maxCx, int maxCz, boolean routeOnly) {
        return find(minCx, minCz, maxCx, maxCz, routeOnly, c -> true);
    }

    /**
     * Structures whose start chunk lies in [minCx..maxCx] x [minCz..maxCz]; routeOnly: only sets the router steers
     * around, and of those that are so for their entrance alone (a mineshaft may start in any chunk) only starts near.
     */
    public List<Site> find(int minCx, int minCz, int maxCx, int maxCz, boolean routeOnly, Predicate<ChunkPos> near) {
        List<int[]> candidates = new ArrayList<>();
        for (int i = 0; i < sets.size(); i++) {
            boolean nearOnly = false;
            if (routeOnly && sets.get(i).value().structures().stream().noneMatch(e -> surface(e.structure()))) {
                if (sets.get(i).value().structures().stream().noneMatch(e -> entrance(e.structure()))) continue;
                nearOnly = true;
            }
            RandomSpreadStructurePlacement spread = (RandomSpreadStructurePlacement) sets.get(i).value().placement();
            int sp = spread.spacing();
            for (int gx = Math.floorDiv(minCx, sp); gx <= Math.floorDiv(maxCx, sp); gx++)
                for (int gz = Math.floorDiv(minCz, sp); gz <= Math.floorDiv(maxCz, sp); gz++) {
                    ChunkPos c = spread.getPotentialStructureChunk(state.getLevelSeed(), gx * sp, gz * sp);
                    if (c.x() < minCx || c.x() > maxCx || c.z() < minCz || c.z() > maxCz) continue;
                    if (nearOnly && (!near.test(c) || !spread.isStructureChunk(state, c.x(), c.z()))) continue;
                    candidates.add(new int[]{i, c.x(), c.z()});
                }
        }
        // the generation-point searches are the slow part (seconds each under terrain mods) and independent: spread
        // them over the scan pool, the way VillageOracle.find does, instead of one after another on this planner
        boolean nested = Thread.currentThread().getName().startsWith("CountryRoads-scan");
        List<java.util.concurrent.CompletableFuture<?>> jobs = new ArrayList<>();
        int[] local = null;
        for (int[] k : candidates) {
            if (memo[k[0]].containsKey(ChunkPos.pack(k[1], k[2]))) continue;
            if (!sets.get(k[0]).value().placement().isStructureChunk(state, k[1], k[2])) continue;
            if (local == null || nested) {
                if (local == null) local = k;
                else at(k);
                continue;
            }
            jobs.add(java.util.concurrent.CompletableFuture.runAsync(() -> at(k), VillageOracle.SCAN));
        }
        if (local != null) at(local);
        for (var j : jobs) j.join();
        List<Site> out = new ArrayList<>();
        for (int[] k : candidates) out.addAll(at(k));
        return out;
    }

    private List<Site> at(int[] k) {
        ChunkPos c = new ChunkPos(k[1], k[2]);
        return memo[k[0]].computeIfAbsent(c.pack(), key -> compute(sets.get(k[0]).value(), c));
    }

    private List<Site> compute(StructureSet set, ChunkPos c) {
        if (!set.placement().isStructureChunk(state, c.x(), c.z())) return List.of();
        List<StructureSet.StructureSelectionEntry> options = new ArrayList<>(set.structures());
        if (options.size() == 1) {
            List<Site> s = tryGenerate(set, options.getFirst(), c);
            return s == null ? List.of() : s;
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
            List<Site> s = tryGenerate(set, selected, c);
            if (s != null) return s;
            options.remove(index);
            total -= selected.weight();
        }
        return List.of();
    }

    /** null when this option fails (try the next); empty when a structure we ignore wins the chunk. */
    private List<Site> tryGenerate(StructureSet set, StructureSet.StructureSelectionEntry entry, ChunkPos c) {
        if (io.github.profetgit.countryroads.compat.IntegratedVillages.cancels(entry.structure(), revision)) return null;
        if (BrokenStructures.is(entry.structure())) return List.of();
        if (revision >= 7 && !StartDry.reaches(level, generator, state, randomState, sampler.get(), set, entry, c)) return null;
        Structure structure = entry.structure().value();
        boolean want = wanted(entry.structure(), extras, revision);
        List<BoundingBox> boxes = BrokenStructures.run(entry.structure(), () -> VillageOracle.jigsaw(() -> {
            var ctx = GenCompat.context(level, generator, sampler.get(), randomState, state.getLevelSeed(), c, structure.biomes()::contains);
            var stub = structure.findValidGenerationPoint(ctx);
            if (stub.isEmpty()) return null;
            if (!want) return List.<BoundingBox>of();
            TestFail.check(entry.structure());
            if (revision >= 3 && VillageOracle.aloft(level, generator, randomState, stub.get().position())) return List.<BoundingBox>of();
            List<BoundingBox> b = new ArrayList<>();
            for (StructurePiece p : io.github.profetgit.countryroads.world.GenCompat.pieces(stub.get().getPiecesBuilder())) b.add(p.getBoundingBox());
            return b;
        }), null);
        if (boxes == null) return BrokenStructures.is(entry.structure()) ? List.of() : null;
        List<BoundingBox> entrances = new ArrayList<>();
        if (!boxes.isEmpty() && entry.structure().unwrapKey().map(k -> k.identifier().getNamespace().equals(BetterMineshafts.NAMESPACE)).orElse(false))
            boxes = BetterMineshafts.boxes(boxes, level, generator, randomState, entrances);
        if (boxes.isEmpty()) return List.of();
        String id = entry.structure().unwrapKey().map(k -> k.identifier().toString()).orElse("?");
        List<BoundingBox> avoid = surface(entry.structure()) ? List.copyOf(boxes) : entrance(entry.structure()) ? List.copyOf(entrances) : List.of();
        return List.of(new Site(id, List.copyOf(boxes), avoid));
    }
}
