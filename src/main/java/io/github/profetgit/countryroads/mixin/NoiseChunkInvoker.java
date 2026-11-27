package io.github.profetgit.countryroads.mixin;

import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
//? if <26.3 {
/*import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.gen.Invoker;
*///?}

/** BatchColumns.ChunkNoise's wrap memoises by identity and calls vanilla's own wrapNew; 26.3 has no ChunkNoise. */
@Mixin(NoiseChunk.class)
public interface NoiseChunkInvoker {
    //? if <26.3 {
    /*@Invoker("wrapNew")
    DensityFunction countryroads$wrapNew(DensityFunction function);
    *///?}
}
