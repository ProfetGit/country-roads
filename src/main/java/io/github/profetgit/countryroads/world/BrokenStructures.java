package io.github.profetgit.countryroads.world;

import io.github.profetgit.countryroads.CountryRoads;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.structure.Structure;

/**
 * Structures our predictions could not generate (a modded jigsaw that throws off the worldgen path). Each one is
 * reported once, then ignored by every oracle: roads treat it as absent instead of re-running the failing jigsaw for
 * every chunk and every planning retry.
 */
public final class BrokenStructures {
    private static final Set<String> BROKEN = ConcurrentHashMap.newKeySet();
    private static final Set<String> SLOW = ConcurrentHashMap.newKeySet();
    private static final long SLOW_MS = Long.getLong("countryroads.slowStructureMs", 5000);

    private BrokenStructures() {}

    public static String id(Holder<Structure> s) {
        return s.unwrapKey().map(k -> k.identifier().toString()).orElse("?");
    }

    public static boolean is(Holder<Structure> s) {
        return !BROKEN.isEmpty() && BROKEN.contains(id(s));
    }

    /** A new world or server: the set starts empty (data packs may differ). */
    public static void clear() {
        BROKEN.clear();
        SLOW.clear();
    }

    static void fail(String id, Throwable t) {
        if (BROKEN.add(id))
            CountryRoads.LOG.warn("Country Roads: could not predict structure {}, roads will ignore it: {}", id, t.toString());
    }

    /** Runs a structure prediction; a failure marks the structure broken and returns fallback. A ConcurrentModificationException is the jigsaw's own retry business and passes through. */
    public static <T> T run(Holder<Structure> s, Supplier<T> work, T fallback) {
        String id = id(s);
        if (BROKEN.contains(id)) return fallback;
        long t0 = System.nanoTime();
        try {
            return work.get();
        } catch (java.util.ConcurrentModificationException e) {
            throw e;
        } catch (RuntimeException | StackOverflowError | LinkageError e) {
            fail(id, e);
            return fallback;
        } finally {
            long ms = (System.nanoTime() - t0) / 1_000_000;
            if (ms > SLOW_MS && SLOW.add(id))
                CountryRoads.LOG.warn("Country Roads: predicting structure {} took {} s (roads wait for it)", id, ms / 1000);
        }
    }
}
