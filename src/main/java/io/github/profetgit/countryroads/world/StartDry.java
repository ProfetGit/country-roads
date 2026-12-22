package io.github.profetgit.countryroads.world;

import io.github.profetgit.countryroads.CountryRoads;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
//? if <26.4 {
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.core.SectionPos;
//?}

/**
 * A dry run of the real start code: some mods cancel a structure's start inside ChunkGenerator.tryGenerateStructure
 * (or Structure.generate), which findValidGenerationPoint never passes. The oracles call the real method with a
 * throw-away chunk and a flag set; our own mixin at the head of Structure.generate (applied after other mods' head
 * hooks) sees the flag, notes that the start got that far and returns an invalid start, so nothing is built. A start
 * that never got that far is an option that fails, like Integrated Villages' cancel.
 */
public final class StartDry {
    private StartDry() {}

    private static final ThreadLocal<boolean[]> PROBE = new ThreadLocal<>();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();
    public static final LongAdder calls = new LongAdder(), nanos = new LongAdder(), cancelled = new LongAdder(), failed = new LongAdder();

    /** Dev: structure ids (comma separated) whose start is cancelled at the head of Structure.generate, standing in for a mod that does. */
    private static final Set<String> CANCEL = Set.of(System.getProperty("countryroads.cancelStart", "").split(","));

    /** Called by the mixin at the head of Structure.generate: true = this is a dry run, return an invalid start. */
    public static boolean reach() {
        boolean[] p = PROBE.get();
        if (p == null) return false;
        p[0] = true;
        return true;
    }

    /** Dev flag: a stand-in for a mod that cancels this structure's start. */
    public static boolean devCancels(Structure s) {
        if (CANCEL.size() == 1 && CANCEL.contains("")) return false;
        var server = CountryRoads.server();
        if (server == null) return false;
        var key = server.registryAccess().lookupOrThrow(Registries.STRUCTURE).getKey(s);
        return key != null && CANCEL.contains(key.toString());
    }

    /** False when something cancels this structure's start in this chunk; true when it gets as far as generating (or when the dry run itself fails). */
    public static boolean reaches(ServerLevel level, ChunkGenerator generator, ChunkGeneratorStructureState state, RandomState rs,
                                  Climate.Sampler sampler, StructureSet set, StructureSet.StructureSelectionEntry entry, ChunkPos c) {
        boolean[] probe = {false};
        long t0 = System.nanoTime();
        PROBE.set(probe);
        try {
            // a mod may build the start itself without passing our hook: then it is not cancelled
            if (run(level, generator, state, rs, sampler, set, entry, c)) probe[0] = true;
        } catch (Throwable t) {
            failed.increment();
            String id = BrokenStructures.id(entry.structure());
            if (WARNED.add(id)) CountryRoads.LOG.warn("Country Roads: dry run of structure {} failed, trusting the prediction: {}", id, t.toString());
            return true;
        } finally {
            PROBE.remove();
            calls.increment();
            nanos.add(System.nanoTime() - t0);
        }
        if (!probe[0]) cancelled.increment();
        return probe[0];
    }

    //? if >=26.4 {
    /*private static boolean run(ServerLevel level, ChunkGenerator generator, ChunkGeneratorStructureState state, RandomState rs,
                            Climate.Sampler sampler, StructureSet set, StructureSet.StructureSelectionEntry entry, ChunkPos c) {
        return new StructureSet(entry.structure(), set.placement()).tryGenerateStartInChunk(generator, level.registryAccess(), state, c, level,
            GenCompat.templates(level), level.dimension(), sampler) != null;
    }
    *///?} else {
    private record Scratch(ServerLevel level, ChunkAccess chunk) {}
    private static final ThreadLocal<Scratch> SCRATCH = new ThreadLocal<>();

    private static ChunkAccess scratch(ServerLevel level) {
        Scratch s = SCRATCH.get();
        if (s == null || s.level != level) {
            //? if >=26.3 {
            ChunkAccess chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, level, level.palettedContainerFactory(), null);
            //?} else {
            /*ChunkAccess chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, level, level.registryAccess().lookupOrThrow(Registries.BIOME), null);
            *///?}
            SCRATCH.set(s = new Scratch(level, chunk));
        }
        return s.chunk;
    }

    private static boolean run(ServerLevel level, ChunkGenerator generator, ChunkGeneratorStructureState state, RandomState rs,
                            Climate.Sampler sampler, StructureSet set, StructureSet.StructureSelectionEntry entry, ChunkPos c) {
        ChunkAccess chunk = scratch(level);
        var invoker = (io.github.profetgit.countryroads.mixin.ChunkGeneratorInvoker) (Object) generator;
        //? if >=26.3 {
        boolean built = invoker.countryroads$tryGenerate(entry, level.structureManager(), level.registryAccess(), rs, GenCompat.templates(level), state.getLevelSeed(),
            chunk, c, level.dimension(), sampler);
        //?} else {
        /*boolean built = invoker.countryroads$tryGenerate(entry, level.structureManager(), level.registryAccess(), rs, GenCompat.templates(level), state.getLevelSeed(),
            chunk, c, SectionPos.bottomOf(chunk));
        *///?}
        if (!built) return false;
        var start = chunk.getStartForStructure(entry.structure().value());
        chunk.setAllStarts(java.util.Map.of());
        return start != null && start.isValid();
    }
    //?}
}
