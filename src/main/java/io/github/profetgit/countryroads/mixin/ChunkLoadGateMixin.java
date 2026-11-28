package io.github.profetgit.countryroads.mixin;

import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
//? if >=1.21 {
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.profetgit.countryroads.plan.RoadGate;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
//?}

/** See {@link io.github.profetgit.countryroads.plan.RoadGate}: a brand-new chunk's load completes once its camp lookup is ready (1.21+). */
@Mixin(ChunkMap.class)
abstract class ChunkLoadGateMixin {
    //? if >=1.21 {
    @Shadow @Final ServerLevel level;

    @Shadow abstract net.minecraft.server.level.ChunkHolder getUpdatingChunkIfPresent(long key);

    @WrapMethod(method = "scheduleChunkLoad")
    private CompletableFuture<ChunkAccess> countryroads$gate(ChunkPos pos, Operation<CompletableFuture<ChunkAccess>> original) {
        return original.call(pos).thenCompose(chunk -> {
            if (chunk == null || chunk.getPersistedStatus() != ChunkStatus.EMPTY) return CompletableFuture.completedFuture(chunk);
            CompletableFuture<Void> ready;
            try {
                var holder = getUpdatingChunkIfPresent(pos.pack());
                ready = RoadGate.camp(level, pos, holder == null ? 100_000 : holder.getTicketLevel() + 8);
            } catch (Throwable t) {
                io.github.profetgit.countryroads.CountryRoads.LOG.error("Road gate failed for chunk {}", pos, t);
                ready = null;
            }
            return ready == null ? CompletableFuture.completedFuture(chunk) : ready.thenApply(v -> chunk);
        });
    }
    //?}
}
