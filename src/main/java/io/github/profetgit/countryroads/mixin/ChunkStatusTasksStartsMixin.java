package io.github.profetgit.countryroads.mixin;

//? if >=26.4 {
/*import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.profetgit.countryroads.plan.EdgePlan;
import io.github.profetgit.countryroads.plan.RoadNetwork;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.HolderGetter;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkStatusTasks.class)
abstract class ChunkStatusTasksStartsMixin {
    // Wayside camps become real structure starts, once the chunk's own structures are there (26.4 makes them off thread).
    @WrapOperation(method = "generateStructureStarts", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/chunk/ChunkGenerator;createStructures(Lnet/minecraft/core/HolderGetter$Provider;Lnet/minecraft/world/level/chunk/ChunkGeneratorStructureState;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplateManager;Lnet/minecraft/resources/ResourceKey;)Ljava/util/concurrent/CompletableFuture;"))
    private static CompletableFuture<?> countryroads$camp(ChunkGenerator generator, HolderGetter.Provider registries, ChunkGeneratorStructureState state,
                                                         StructureManager structures, ChunkAccess chunk, StructureTemplateManager templates, ResourceKey<Level> dimension,
                                                         Operation<CompletableFuture<?>> original, WorldGenContext context, ChunkStep step,
                                                         StaticCache2D<GenerationChunkHolder> chunks, ChunkAccess centre) {
        return original.call(generator, registries, state, structures, chunk, templates, dimension).thenApply(done -> {
            countryroads$addCamp(context.level(), chunk);
            return done;
        });
    }

    private static void countryroads$addCamp(ServerLevel level, ChunkAccess chunk) {
        try {
            RoadNetwork n = io.github.profetgit.countryroads.gen.GenContext.skipRoads() ? null : RoadNetwork.get(level);
            // no camps in this game or world: nothing here reads a plan (waiting for them held a generation thread per chunk)
            if (n == null || !n.camps.available()) return;
            int cx = chunk.getPos().x(), cz = chunk.getPos().z();
            // the wait cap may let this chunk through before its plans are done: then it gets no camp
            boolean ready = n.plansReady(cx, cz, 80) || io.github.profetgit.countryroads.plan.RoadGate.awaitOrRelease(() -> n.plansReady(cx, cz, 80), chunk.getPos());
            io.github.profetgit.countryroads.plan.RoadGate.campDone(chunk.getPos(), !ready);
            if (!ready) return;
            EdgePlan p = n.campAt(cx, cz);
            if (p != null) n.camps.addStart(chunk, p);
        } catch (Throwable t) {
            io.github.profetgit.countryroads.CountryRoads.LOG.error("Wayside camp failed for chunk {}", chunk.getPos(), t);
        }
    }
}
*///?} else if >=1.21 {
import io.github.profetgit.countryroads.plan.EdgePlan;
import io.github.profetgit.countryroads.plan.RoadNetwork;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkStatusTasks.class)
abstract class ChunkStatusTasksStartsMixin {
    // Wayside camps become real structure starts, before the level announces this chunk's starts.
    @Inject(method = "generateStructureStarts", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerLevel;onStructureStartsAvailable(Lnet/minecraft/world/level/chunk/ChunkAccess;)V"))
    private static void countryroads$camp(WorldGenContext context, ChunkStep step, StaticCache2D<GenerationChunkHolder> chunks, ChunkAccess chunk,
                                          CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        ServerLevel level = context.level();
        if (!level.getServer().getWorldGenSettings().options().generateStructures()) return;
        try {
            RoadNetwork n = io.github.profetgit.countryroads.gen.GenContext.skipRoads() ? null : RoadNetwork.get(level);
            // no camps in this game or world: nothing here reads a plan (waiting for them held a generation thread per chunk)
            if (n == null || !n.camps.available()) return;
            int cx = chunk.getPos().x(), cz = chunk.getPos().z();
            // the wait cap may let this chunk through before its plans are done: then it gets no camp
            boolean ready = n.plansReady(cx, cz, 80) || io.github.profetgit.countryroads.plan.RoadGate.awaitOrRelease(() -> n.plansReady(cx, cz, 80), chunk.getPos());
            io.github.profetgit.countryroads.plan.RoadGate.campDone(chunk.getPos(), !ready);
            if (!ready) return;
            EdgePlan p = n.campAt(chunk.getPos().x(), chunk.getPos().z());
            if (p != null) n.camps.addStart(chunk, p);
        } catch (Throwable t) {
            io.github.profetgit.countryroads.CountryRoads.LOG.error("Wayside camp failed for chunk {}", chunk.getPos(), t);
        }
    }
}
//?} else {
/*import io.github.profetgit.countryroads.plan.EdgePlan;
import io.github.profetgit.countryroads.plan.RoadNetwork;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Wayside camps become real structure starts at the end of createStructures (generation only, and only with structures on), as on the newer versions' STRUCTURE_STARTS step.
@Mixin(ChunkGenerator.class)
abstract class ChunkStatusTasksStartsMixin {
    @Inject(method = "createStructures", at = @At("RETURN"))
    private void countryroads$camp(RegistryAccess registries, ChunkGeneratorStructureState state, StructureManager structures, ChunkAccess chunk,
                                   StructureTemplateManager templates, CallbackInfo ci) {
        if (!(((StructureManagerAccessor) structures).countryroads$level() instanceof ServerLevel level)) return;
        try {
            RoadNetwork n = io.github.profetgit.countryroads.gen.GenContext.skipRoads() ? null : RoadNetwork.get(level);
            // no camps in this game or world: nothing here reads a plan (waiting for them held a generation thread per chunk)
            if (n == null || !n.camps.available()) return;
            int cx = chunk.getPos().x(), cz = chunk.getPos().z();
            // the wait cap may let this chunk through before its plans are done: then it gets no camp
            boolean ready = n.plansReady(cx, cz, 80) || io.github.profetgit.countryroads.plan.RoadGate.awaitOrRelease(() -> n.plansReady(cx, cz, 80), chunk.getPos());
            io.github.profetgit.countryroads.plan.RoadGate.campDone(chunk.getPos(), !ready);
            if (!ready) return;
            EdgePlan p = n.campAt(chunk.getPos().x(), chunk.getPos().z());
            if (p != null) n.camps.addStart(chunk, p);
        } catch (Throwable t) {
            io.github.profetgit.countryroads.CountryRoads.LOG.error("Wayside camp failed for chunk {}", chunk.getPos(), t);
        }
    }
}
*///?}
