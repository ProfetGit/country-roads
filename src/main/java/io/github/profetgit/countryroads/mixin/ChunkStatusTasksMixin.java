package io.github.profetgit.countryroads.mixin;

//? if >=1.21 {
import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.gen.GenContext;
import io.github.profetgit.countryroads.paint.RoadPainter;
import io.github.profetgit.countryroads.plan.ChunkMask;
import java.util.concurrent.CompletableFuture;
import net.minecraft.util.StaticCache2D;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkStatusTasks.class)
abstract class ChunkStatusTasksMixin {
    @Inject(method = "generateFeatures", at = @At("HEAD"))
    private static void countryroads$begin(WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> chunks, ChunkAccess chunk,
                                           CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        try {
            GenContext.begin(context.level(), chunk.getPos());
        } catch (Throwable t) {
            GenContext.end();
            CountryRoads.LOG.error("Road planning failed for chunk {}", chunk.getPos(), t);
        }
    }

    @Inject(method = "generateFeatures", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/levelgen/blending/Blender;generateBorderTicks(Lnet/minecraft/server/level/WorldGenRegion;Lnet/minecraft/world/level/chunk/ChunkAccess;)V"))
    private static void countryroads$paint(WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> chunks, ChunkAccess chunk,
                                           CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        try {
            ChunkMask m = GenContext.mask(chunk.getPos());
            var network = io.github.profetgit.countryroads.plan.RoadNetwork.get(context.level());
            if (m != null) RoadPainter.paint(chunk, m, network == null ? java.util.List.of() : network.streets(chunk.getPos().x(), chunk.getPos().z()),
                (x, z) -> countryroads$neighbourTop(chunks, x, z), (cx, cz) -> countryroads$painted(chunks, cx, cz));
            else if (network != null && !GenContext.skipRoads() && !io.github.profetgit.countryroads.plan.RoadGate.deferred(chunk.getPos()))
                io.github.profetgit.countryroads.world.RoadColumns.store(chunk, io.github.profetgit.countryroads.world.RoadColumns.empty());
            if (io.github.profetgit.countryroads.retro.Retrofit.TRACE)
                CountryRoads.LOG.info("CR-RT gen {} mask={} on {} stored={} chunk={}@{}", chunk.getPos(), m == null ? "none" : m.any() ? "road" : "empty", Thread.currentThread().getName(),
                    io.github.profetgit.countryroads.world.RoadColumns.get(chunk) != null, chunk.getClass().getSimpleName(), System.identityHashCode(chunk));
        } catch (Throwable t) {
            CountryRoads.LOG.error("Road painting failed for chunk {}", chunk.getPos(), t);
        } finally {
            GenContext.end();
        }
    }

    // A neighbouring chunk once it is painted (its FEATURES step done), else null.
    private static ChunkAccess countryroads$painted(StaticCache2D<GenerationChunkHolder> chunks, int cx, int cz) {
        try {
            if (!chunks.contains(cx, cz)) return null;
            ChunkAccess nb = chunks.get(cx, cz).getChunkIfPresentUnchecked(net.minecraft.world.level.chunk.status.ChunkStatus.FEATURES);
            return nb != null && io.github.profetgit.countryroads.world.RoadColumns.handled(nb) ? nb : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // Surface of an already painted connector column in a neighbouring chunk, or RoadPainter.NO_TOP.
    private static int countryroads$neighbourTop(StaticCache2D<GenerationChunkHolder> chunks, int x, int z) {
        try {
            int cx = x >> 4, cz = z >> 4;
            if (!chunks.contains(cx, cz)) return RoadPainter.NO_TOP;
            ChunkAccess nb = chunks.get(cx, cz).getChunkIfPresentUnchecked(net.minecraft.world.level.chunk.status.ChunkStatus.FEATURES);
            if (nb == null || !io.github.profetgit.countryroads.world.RoadColumns.handled(nb)) return RoadPainter.NO_TOP;
            ChunkMask nm = GenContext.mask(nb.getPos());
            if (nm == null) return RoadPainter.NO_TOP;
            int i = ChunkMask.idx(x & 15, z & 15);
            if (!nm.conn[i] || nm.in[i] < 0 || nm.connD[i] >= RoadPainter.CONN_EASE || nm.kind[i] != io.github.profetgit.countryroads.plan.EdgePlan.GROUND) return RoadPainter.NO_TOP;
            net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
            int from = Math.round(nm.y[i]) + 10, to = Math.max(nb.getMinY(), from - 40);
            for (int y = from; y >= to; y--)
                if (io.github.profetgit.countryroads.paint.PaintRules.terrain(nb.getBlockState(pos.set(x, y, z)))) return y;
            return RoadPainter.NO_TOP;
        } catch (RuntimeException e) {
            return RoadPainter.NO_TOP;
        }
    }
}
//?} else {
/*import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.gen.GenContext;
import io.github.profetgit.countryroads.paint.RoadPainter;
import io.github.profetgit.countryroads.plan.ChunkMask;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// 1.20.1: the FEATURES step is a lambda in ChunkStatus, so the hooks sit on the generator call it makes (applyBiomeDecoration, then Blender.generateBorderTicks)
@Mixin(ChunkGenerator.class)
abstract class ChunkStatusTasksMixin {
    @Inject(method = "applyBiomeDecoration", at = @At("HEAD"))
    private void countryroads$begin(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        try {
            GenContext.begin(level.getLevel(), chunk.getPos());
        } catch (Throwable t) {
            GenContext.end();
            CountryRoads.LOG.error("Road planning failed for chunk {}", chunk.getPos(), t);
        }
    }

    @Inject(method = "applyBiomeDecoration", at = @At("RETURN"))
    private void countryroads$paint(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        try {
            ChunkMask m = GenContext.mask(chunk.getPos());
            var network = io.github.profetgit.countryroads.plan.RoadNetwork.get(level.getLevel());
            if (m != null) RoadPainter.paint(chunk, m, network == null ? java.util.List.of() : network.streets(chunk.getPos().x(), chunk.getPos().z()),
                (x, z) -> countryroads$neighbourTop((WorldGenRegion) level, x, z), (cx, cz) -> countryroads$painted((WorldGenRegion) level, cx, cz));
            else if (network != null && !GenContext.skipRoads() && !io.github.profetgit.countryroads.plan.RoadGate.deferred(chunk.getPos()))
                io.github.profetgit.countryroads.world.RoadColumns.store(chunk, io.github.profetgit.countryroads.world.RoadColumns.empty());
            if (io.github.profetgit.countryroads.retro.Retrofit.TRACE)
                CountryRoads.LOG.info("CR-RT gen {} mask={} on {} stored={} chunk={}@{}", chunk.getPos(), m == null ? "none" : m.any() ? "road" : "empty", Thread.currentThread().getName(),
                    io.github.profetgit.countryroads.world.RoadColumns.get(chunk) != null, chunk.getClass().getSimpleName(), System.identityHashCode(chunk));
        } catch (Throwable t) {
            CountryRoads.LOG.error("Road painting failed for chunk {}", chunk.getPos(), t);
        } finally {
            GenContext.end();
        }
    }

    // A neighbouring chunk once it is painted, else null.
    private static ChunkAccess countryroads$painted(WorldGenRegion region, int cx, int cz) {
        try {
            if (!region.hasChunk(cx, cz)) return null;
            ChunkAccess nb = region.getChunk(cx, cz);
            return nb != null && io.github.profetgit.countryroads.world.RoadColumns.handled(nb) ? nb : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // Surface of an already painted connector column in a neighbouring chunk, or RoadPainter.NO_TOP.
    private static int countryroads$neighbourTop(WorldGenRegion region, int x, int z) {
        try {
            int cx = x >> 4, cz = z >> 4;
            if (!region.hasChunk(cx, cz)) return RoadPainter.NO_TOP;
            ChunkAccess nb = region.getChunk(cx, cz);
            if (nb == null || !io.github.profetgit.countryroads.world.RoadColumns.handled(nb)) return RoadPainter.NO_TOP;
            ChunkMask nm = GenContext.mask(nb.getPos());
            if (nm == null) return RoadPainter.NO_TOP;
            int i = ChunkMask.idx(x & 15, z & 15);
            if (!nm.conn[i] || nm.in[i] < 0 || nm.connD[i] >= RoadPainter.CONN_EASE || nm.kind[i] != io.github.profetgit.countryroads.plan.EdgePlan.GROUND) return RoadPainter.NO_TOP;
            net.minecraft.core.BlockPos.MutableBlockPos pos = new net.minecraft.core.BlockPos.MutableBlockPos();
            int from = Math.round(nm.y[i]) + 10, to = Math.max(nb.getMinY(), from - 40);
            for (int y = from; y >= to; y--)
                if (io.github.profetgit.countryroads.paint.PaintRules.terrain(nb.getBlockState(pos.set(x, y, z)))) return y;
            return RoadPainter.NO_TOP;
        } catch (RuntimeException e) {
            return RoadPainter.NO_TOP;
        }
    }
}
*///?}
