package io.github.profetgit.countryroads.mixin;

import io.github.profetgit.countryroads.world.StartDry;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Dev only (-Dcountryroads.cancelStart=<structure id>): stands in for another mod that cancels a start; early priority, so it runs before StructureDryMixin. */
@Mixin(value = Structure.class, priority = 500)
abstract class StructureCancelMixin {
    @Inject(method = "generate", at = @At("HEAD"), cancellable = true)
    private void countryroads$cancel(CallbackInfoReturnable<StructureStart> cir) {
        if (StartDry.devCancels((Structure) (Object) this)) {
            //? if >=26.4 {
            /*cir.setReturnValue(null);
            *///?} else {
            cir.setReturnValue(StructureStart.INVALID_START);
            //?}
        }
    }
}
