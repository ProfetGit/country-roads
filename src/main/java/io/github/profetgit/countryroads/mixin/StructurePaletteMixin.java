package io.github.profetgit.countryroads.mixin;

import io.github.profetgit.countryroads.world.VillageOracle;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The palette's per-block cache is a plain HashMap that worldgen threads already share; a concurrent one lets the planners replay villages in parallel. */
@Mixin(StructureTemplate.Palette.class)
public abstract class StructurePaletteMixin {
    @Shadow @Final @Mutable private Map<Block, List<StructureTemplate.StructureBlockInfo>> cache;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void countryroads$concurrentCache(CallbackInfo ci) {
        cache = new ConcurrentHashMap<>(cache);
        VillageOracle.concurrentPalettes = true;
    }
}
