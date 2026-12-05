package io.github.profetgit.countryroads.mixin;

import io.github.profetgit.countryroads.world.RoadColumns;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelChunk.class)
abstract class LevelChunkRoadMixin {
    /** Any block change in a loaded chunk (explosions, /fill, WorldEdit, pistons): a removed road surface stops counting as road. */
    @Inject(method = "setBlockState", at = @At("RETURN"))
    //? if >=1.21.11 {
    private void countryroads$roadGone(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> cir) {
    //?} else {
    /*private void countryroads$roadGone(BlockPos pos, BlockState state, boolean moving, CallbackInfoReturnable<BlockState> cir) {
    *///?}
        BlockState old = cir.getReturnValue();
        if (old == null) return;
        LevelChunk self = (LevelChunk) (Object) this;
        if (self.getLevel() instanceof ServerLevel level) RoadColumns.changed(level, self, pos, old, state);
    }
}
