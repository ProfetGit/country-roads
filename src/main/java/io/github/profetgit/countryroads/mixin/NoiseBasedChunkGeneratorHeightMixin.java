package io.github.profetgit.countryroads.mixin;

import io.github.profetgit.countryroads.world.FastHeights;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Heights for Country Roads' own structure replays come from its terrain cache (FastHeights); untouched otherwise. */
//? if >=26.4 {
/*@Mixin(ChunkGenerator.class)
*///?} else {
@Mixin(NoiseBasedChunkGenerator.class)
//?}
public abstract class NoiseBasedChunkGeneratorHeightMixin {
    //? if >=26.4 {
    /*@Inject(method = "getFirstFreeHeight", at = @At("HEAD"), cancellable = true)
    *///?} else {
    @Inject(method = "getBaseHeight", at = @At("HEAD"), cancellable = true)
    //?}
    private void countryroads$cachedHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor accessor, RandomState rs, CallbackInfoReturnable<Integer> cir) {
        if (!((Object) this instanceof NoiseBasedChunkGenerator)) return;
        int y = FastHeights.height((ChunkGenerator) (Object) this, x, z, type, accessor, rs);
        if (y != Integer.MIN_VALUE) cir.setReturnValue(y);
    }
}
