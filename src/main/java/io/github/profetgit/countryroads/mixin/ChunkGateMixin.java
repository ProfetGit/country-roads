package io.github.profetgit.countryroads.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.profetgit.countryroads.plan.RoadGate;
import java.util.concurrent.CompletableFuture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
//? if >=1.21 {
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;

/** See {@link RoadGate}: the step before a new chunk's FEATURES (CARVERS; TERRAIN on 26.3) completes once its road mask is ready (vanilla and C2ME call this). */
@Mixin(ChunkStep.class)
abstract class ChunkGateMixin {
    @Shadow public abstract ChunkStatus targetStatus();

    @WrapMethod(method = "apply")
    private CompletableFuture<ChunkAccess> countryroads$gate(WorldGenContext context, StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk,
                                                            Operation<CompletableFuture<ChunkAccess>> original) {
        if (targetStatus() == ChunkStatus.STRUCTURE_STARTS && chunk.getPersistedStatus().isBefore(ChunkStatus.STRUCTURE_STARTS)) {
            // the camp hook in this step reads plans: hold the step back until they are done instead of a generation thread
            CompletableFuture<Void> camp = null;
            try {
                if (!io.github.profetgit.countryroads.gen.GenContext.skipRoads() && context.level().getServer().getWorldGenSettings().options().generateStructures()) {
                    GenerationChunkHolder holder = cache.get(chunk.getPos().x(), chunk.getPos().z());
                    camp = RoadGate.campStep(context.level(), chunk.getPos(), holder == null ? 100_000 : holder.getTicketLevel() + 8);
                }
            } catch (Throwable t) {
                io.github.profetgit.countryroads.CountryRoads.LOG.error("Camp gate failed for chunk {}", chunk.getPos(), t);
            }
            return camp == null ? original.call(context, cache, chunk) : camp.thenComposeAsync(v -> original.call(context, cache, chunk), RoadGate.STARTS);
        }
        ChunkStatus gate = ChunkStatus.FEATURES.getParent();
        boolean fresh = targetStatus() == gate && chunk.getPersistedStatus().isBefore(gate);
        CompletableFuture<ChunkAccess> f = original.call(context, cache, chunk);
        if (!fresh || io.github.profetgit.countryroads.gen.GenContext.skipRoads()) return f;
        CompletableFuture<Void> ready;
        try {
            GenerationChunkHolder holder = cache.get(chunk.getPos().x(), chunk.getPos().z());
            ready = RoadGate.masks(context.level(), chunk.getPos(), 0, holder == null ? 100_000 : holder.getTicketLevel());
        } catch (Throwable t) {
            io.github.profetgit.countryroads.CountryRoads.LOG.error("Road gate failed for chunk {}", chunk.getPos(), t);
            return f;
        }
        return ready == null ? f : f.thenCombine(ready, (c, v) -> c);
    }
}
//?} else {
/*import com.mojang.datafixers.util.Either;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.thread.BlockableEventLoop;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Final;

// See RoadGate: FEATURES (the chunk and its 8 neighbours' masks) and STRUCTURE_STARTS (the camp lookup) are scheduled
// once their plans are ready, from the server thread's chunk executor as vanilla schedules them.
@Mixin(ChunkMap.class)
abstract class ChunkGateMixin {
    @Shadow @Final ServerLevel level;
    @Shadow @Final private BlockableEventLoop<Runnable> mainThreadExecutor;

    @WrapMethod(method = "scheduleChunkGeneration")
    private CompletableFuture<Either<ChunkAccess, ChunkHolder.ChunkLoadingFailure>> countryroads$gate(ChunkHolder holder, ChunkStatus status,
                                                                                                    Operation<CompletableFuture<Either<ChunkAccess, ChunkHolder.ChunkLoadingFailure>>> original) {
        CompletableFuture<Void> ready = null;
        try {
            if (status == ChunkStatus.FEATURES) ready = RoadGate.masks(level, holder.getPos(), 1, holder.getTicketLevel());
            else if (status == ChunkStatus.STRUCTURE_STARTS) ready = RoadGate.camp(level, holder.getPos(), holder.getTicketLevel() + 8);
        } catch (Throwable t) {
            io.github.profetgit.countryroads.CountryRoads.LOG.error("Road gate failed for chunk {}", holder.getPos(), t);
        }
        if (ready == null) return original.call(holder, status);
        return ready.thenComposeAsync(v -> original.call(holder, status), mainThreadExecutor);
    }
}
*///?}
