package slabtest;

import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

/** Stand-in for a terrain-slab mod: slabs of grass, dirt, sand, stone in the slabtest namespace (test only, never in the mod jar). */
public class SlabTest implements ModInitializer {
    public static final String[] NAMES = {"grass_slab", "dirt_slab", "sand_slab", "stone_slab", "snow_slab", "gravel_slab", "red_sand_slab"};

    @Override
    public void onInitialize() {
        for (String n : NAMES) {
            ResourceKey<net.minecraft.world.level.block.Block> key = ResourceKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("slabtest", n));
            Registry.register(BuiltInRegistries.BLOCK, key, new SlabBlock(BlockBehaviour.Properties.of().setId(key).strength(0.6f)));
        }
    }
}
