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
 *
 * <p>Lithium and Canary overwrite getChunk and wait in their own getChunkBlocking (same parameters): priority 1100
 * orders this after their 1000, which is what lets Mixin inject into the method they merged, and the second pair of
 * injectors follows the wait there. Any other mod that replaces these: the injectors find nothing (require 0), and
 * this mixin sits in countryroads.optional.mixins.json, so a clash costs the wait cap, never the game.
 */
@Mixin(value = ServerChunkCache.class, priority = 1100)
abstract class ChunkWaitMixin {
    @Shadow @Final ServerLevel level;

    @Inject(method = "getChunk",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V"),
        require = 0)
    private void countryroads$urgent(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<?> cir) {
        countryroads$begin(x, z, load);
    }

    @Inject(method = "getChunkBlocking", remap = false,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V", remap = true),
        require = 0)
    private void countryroads$urgentMerged(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<?> cir) {
        countryroads$begin(x, z, load);
    }

    @Inject(method = "getChunkBlocking", remap = false,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V", shift = At.Shift.AFTER, remap = true),
        require = 0)
    private void countryroads$waitedMerged(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<?> cir) {
        io.github.profetgit.countryroads.plan.RoadGate.waitEnd(level, x, z);
    }

    private void countryroads$begin(int x, int z, boolean load) {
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
