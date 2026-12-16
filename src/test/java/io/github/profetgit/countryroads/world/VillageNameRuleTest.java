package io.github.profetgit.countryroads.world;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.structure.Structure;
import org.junit.jupiter.api.Test;

/** GitHub issue 1: which structure names the name rule takes for a village or town. */
class VillageNameRuleTest {
    private static Holder<Structure> structure(String namespace, String path) {
        return Holder.Reference.createStandAlone(new HolderOwner<Structure>() {},
            ResourceKey.create(Registries.STRUCTURE, Identifier.fromNamespaceAndPath(namespace, path)));
    }

    @Test
    void villagesAndTownsAreTakenByName() {
        assertTrue(VillageOracle.nameRule(structure("terralith", "fortified_village")));
        assertTrue(VillageOracle.nameRule(structure("nova_structures", "village_birch")));
        assertTrue(VillageOracle.nameRule(structure("somemod", "plains_villages")));
        assertTrue(VillageOracle.nameRule(structure("cobbletowns", "desert_town")));
    }

    @Test
    void aVillagerStatueIsNotAVillage() {
        assertFalse(VillageOracle.nameRule(structure("mvs", "villager_statue")));
    }

    @Test
    void ruinsAndHallsStayOut() {
        assertFalse(VillageOracle.nameRule(structure("somemod", "village_ruins")));
        assertFalse(VillageOracle.nameRule(structure("somemod", "town_hall")));
    }
}
