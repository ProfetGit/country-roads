package io.github.profetgit.countryroads.mixin;

import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
//? if <26.4 {
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.gen.Invoker;
//?}

/** StartDry calls the real start code; 26.4 moved it to StructureSet, which is public there. */
@Mixin(ChunkGenerator.class)
public interface ChunkGeneratorInvoker {
    //? if >=26.4 {
    //?} else if >=26.3 {
    @Invoker("tryGenerateStructure")
    boolean countryroads$tryGenerate(StructureSet.StructureSelectionEntry selected, StructureManager structures, RegistryAccess registries, RandomState rs,
                                     StructureTemplateManager templates, long seed, ChunkAccess chunk, ChunkPos pos,
                                     net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension, net.minecraft.world.level.biome.Climate.Sampler sampler);
    //?} else {
    /*@Invoker("tryGenerateStructure")
    boolean countryroads$tryGenerate(StructureSet.StructureSelectionEntry selected, StructureManager structures, RegistryAccess registries, RandomState rs,
                                     StructureTemplateManager templates, long seed, ChunkAccess chunk, ChunkPos pos, net.minecraft.core.SectionPos section);
    *///?}
}
