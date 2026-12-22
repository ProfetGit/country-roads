package io.github.profetgit.countryroads.mixin;

import io.github.profetgit.countryroads.world.StartDry;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Late priority: other mods' head hooks (which may cancel a start) run before this one, so a dry run only gets here when none did. */
@Mixin(value = Structure.class, priority = 5000)
abstract class StructureDryMixin {
    @Inject(method = "generate", at = @At("HEAD"), cancellable = true)
    private void countryroads$dry(CallbackInfoReturnable<StructureStart> cir) {
        if (StartDry.reach()) {
            //? if >=26.4 {
            /*cir.setReturnValue(null);
            *///?} else {
            cir.setReturnValue(StructureStart.INVALID_START);
            //?}
        }
    }
}
