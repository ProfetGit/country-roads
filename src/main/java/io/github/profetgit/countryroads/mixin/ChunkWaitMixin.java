package io.github.profetgit.countryroads.mixin;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
//? if >=1.21 {
import net.minecraft.world.level.chunk.status.ChunkStatus;
//?} else {
/*import net.minecraft.world.level.chunk.ChunkStatus;
*///?}

/**
 * The server thread is about to wait for a chunk (a respawn, a teleport, a block read in unloaded ground): the road
 * plans that chunk and its neighbours need go to the front of the planner queue, and RoadGate's wait cap starts
 * counting. Only the slow path, never the cached lookups every block access makes.
 */
@Mixin(ServerChunkCache.class)
abstract class ChunkWaitMixin {
    @Shadow @Final ServerLevel level;

    @Inject(method = "getChunk",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V"),
        require = 0)
    private void countryroads$urgent(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<?> cir) {
        // load=false waits too: a collision check by a player on the edge of new ground waits for a chunk still generating
        try {
            io.github.profetgit.countryroads.plan.RoadGate.waitBegin(level, x, z, load);
        } catch (Throwable t) {
            io.github.profetgit.countryroads.CountryRoads.LOG.warn("Road urgency for chunk {},{} failed: {}", x, z, t.toString());
        }
    }

    // the wait is over (RoadGate's wait cap stops counting it)
    @Inject(method = "getChunk",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V", shift = At.Shift.AFTER),
        require = 0)
    private void countryroads$waited(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<?> cir) {
        io.github.profetgit.countryroads.plan.RoadGate.waitEnd(level, x, z);
    }
}
