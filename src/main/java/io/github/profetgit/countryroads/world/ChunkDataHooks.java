package io.github.profetgit.countryroads.world;

import io.github.profetgit.countryroads.CountryRoads;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.level.chunk.ChunkAccess;
//? if >=1.21.11 {
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
//?} else {
/*import net.minecraft.nbt.CompoundTag;
*///?}

/**
 * NeoForge and Forge: the loader's own chunk save and load events carry the road columns too, beside the chunk-NBT
 * mixins (chunkmixin/SerializableChunkDataMixin). In a big NeoForge pack (Craftoria, 2026-11-29) chunks were saved
 * without that mixin's write ever running, so every chunk lost its road columns on its first save: no speed bonus or
 * spawn rule, and the road painted again on every load. The events fire whoever builds the data; each side fills in
 * only what is missing, so the two paths never disagree.
 */
public final class ChunkDataHooks {
    public static final String KEY = "countryroads:road_columns";
    public static final AtomicLong savedByEvent = new AtomicLong(), loadedByEvent = new AtomicLong();
    private static volatile boolean traced;

    private ChunkDataHooks() {}

    //? if >=1.21.11 {
    public static void saved(ChunkAccess chunk, SerializableChunkData data) {
        RoadColumns cols = RoadColumns.get(chunk);
        if (cols == null || data == null) return;
        RoadColumnsHolder h = (RoadColumnsHolder) (Object) data;
        if (h.countryroads$cols() != null) return;
        h.countryroads$setCols(new RoadColumns(java.util.Arrays.copyOf(cols.bits(), cols.bits().length)));
        savedByEvent.incrementAndGet();
        trace(chunk);
    }

    public static void loaded(ChunkAccess chunk, SerializableChunkData data) {
        if (data == null || RoadColumns.get(chunk) != null) return;
        RoadColumns cols = ((RoadColumnsHolder) (Object) data).countryroads$cols();
        if (cols == null) return;
        RoadColumns.store.set(chunk, cols);
        loadedByEvent.incrementAndGet();
    }
    //?} else {
    /*public static void saved(ChunkAccess chunk, CompoundTag tag) {
        RoadColumns cols = RoadColumns.get(chunk);
        if (cols == null || tag == null || tag.contains(KEY, 12)) return;
        tag.putLongArray(KEY, cols.bits());
        savedByEvent.incrementAndGet();
        trace(chunk);
    }

    public static void loaded(ChunkAccess chunk, CompoundTag tag) {
        if (tag == null || !tag.contains(KEY, 12) || RoadColumns.get(chunk) != null) return;
        RoadColumns.store.set(chunk, new RoadColumns(tag.getLongArray(KEY)));
        loadedByEvent.incrementAndGet();
    }
    *///?}

    private static void trace(ChunkAccess chunk) {
        if (traced) return;
        traced = true;
        CountryRoads.LOG.info("Chunk {} was saved by another route than Minecraft's own chunk writer (another mod's chunk saving); Country Roads"
            + " stores its road data through the loader's save event instead. Further cases are counted, not logged.", chunk.getPos(),
            io.github.profetgit.countryroads.retro.Retrofit.TRACE ? new Throwable("saved from") : null);
    }
}
