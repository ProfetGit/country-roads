package io.github.profetgit.countryroads.world;

import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.structure.Structure;

/** Dev: -Dcountryroads.failStructure=id[,id] makes our prediction of that structure throw, to test the broken-structure path. */
final class TestFail {
    private static final String IDS = System.getProperty("countryroads.failStructure", "");

    private TestFail() {}

    static void check(Holder<Structure> s) {
        if (!IDS.isEmpty() && java.util.Arrays.asList(IDS.split(",")).contains(BrokenStructures.id(s)))
            throw new IllegalStateException("countryroads.failStructure " + BrokenStructures.id(s));
    }
}
