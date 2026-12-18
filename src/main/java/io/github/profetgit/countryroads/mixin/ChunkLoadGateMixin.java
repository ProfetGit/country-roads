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

/**
 * See {@link io.github.profetgit.countryroads.plan.RoadGate} (1.21+): a brand-new chunk's load completes once its camp
 * lookup is ready, and a half-made chunk saved just before its features (the rim of every generated area) once its road
 * data is: it has passed the gate in {@link ChunkGateMixin}, and plans are made anew every session.
 */
@Mixin(ChunkMap.class)
abstract class ChunkLoadGateMixin {
    //? if >=1.21 {
    @Shadow @Final ServerLevel level;

    @Shadow abstract net.minecraft.server.level.ChunkHolder getUpdatingChunkIfPresent(long key);

    @WrapMethod(method = "scheduleChunkLoad")
    private CompletableFuture<ChunkAccess> countryroads$gate(ChunkPos pos, Operation<CompletableFuture<ChunkAccess>> original) {
        return original.call(pos).thenCompose(chunk -> {
            if (chunk == null) return CompletableFuture.completedFuture(chunk);
            ChunkStatus status = chunk.getPersistedStatus();
            boolean rim = status == ChunkStatus.FEATURES.getParent();
            if (status != ChunkStatus.EMPTY && !rim) return CompletableFuture.completedFuture(chunk);
            CompletableFuture<Void> ready;
            try {
                var holder = getUpdatingChunkIfPresent(pos.pack());
                int ticket = holder == null ? 100_000 : holder.getTicketLevel();
                ready = !rim ? RoadGate.camp(level, pos, ticket + 8)
                    : io.github.profetgit.countryroads.gen.GenContext.skipRoads() ? null : RoadGate.masks(level, pos, 1, ticket);
            } catch (Throwable t) {
                io.github.profetgit.countryroads.CountryRoads.LOG.error("Road gate failed for chunk {}", pos, t);
                ready = null;
            }
            return ready == null ? CompletableFuture.completedFuture(chunk) : ready.thenApply(v -> chunk);
        });
    }
    //?}
}
