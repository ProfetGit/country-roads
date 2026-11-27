package io.github.profetgit.countryroads.mixin;

//? if >=26.3 {
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
//?} else {
/*import net.minecraft.world.level.levelgen.DensityFunctions;
*///?}
import org.spongepowered.asm.mixin.Mixin;
//? if <26.2 {
/*import io.github.profetgit.countryroads.world.BatchColumns;
import net.minecraft.core.Holder;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
*///?}

/**
 * While Country Roads builds its own NoiseChunk (BatchColumns.ChunkNoise), a density function another one refers to by
 * name is mapped once instead of once per reference: the graph is walked as a DAG, not as the tree it expands to.
 * Inactive (no thread-local memo) for every other NoiseChunk. 26.2+ maps through mapChildren and is left alone.
 */
@Mixin(DensityFunctions.HolderHolder.class)
public abstract class HolderHolderMixin {
    //? if <26.2 {
    /*@Shadow public abstract Holder<DensityFunction> function();

    @Inject(method = "mapAll", at = @At("HEAD"), cancellable = true)
    private void countryroads$mapOnce(DensityFunction.Visitor visitor, CallbackInfoReturnable<DensityFunction> cir) {
        var memo = BatchColumns.DAG.get();
        if (memo == null) return;
        DensityFunction hit = memo.get(function());
        if (hit != null) cir.setReturnValue(hit);
    }

    @Inject(method = "mapAll", at = @At("RETURN"))
    private void countryroads$remember(DensityFunction.Visitor visitor, CallbackInfoReturnable<DensityFunction> cir) {
        var memo = BatchColumns.DAG.get();
        if (memo != null) memo.putIfAbsent(function(), cir.getReturnValue());
    }
    *///?}
}
