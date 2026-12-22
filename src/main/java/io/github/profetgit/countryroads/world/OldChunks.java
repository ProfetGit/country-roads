package io.github.profetgit.countryroads.world;

import io.github.profetgit.countryroads.CountryRoads;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelResource;

/**
 * A world that already had chunks when Country Roads first saw it (made without the mod, or with other terrain,
 * datapacks or a version before): the villages its saved chunks hold are the real ones. The first time the mod starts
 * on such a world it writes down which chunks existed (one bit per chunk, from the region file headers) under
 * data/countryroads/chunks.bin; from then on a village the oracle predicts in one of those chunks is kept only when
 * the chunk's saved structure starts hold it. The snapshot is written once and never changes, so the roads do not
 * either. Chunks outside it, a missing file and anything unreadable behave as before.
 */
public final class OldChunks {
    private OldChunks() {}

    private static final String FILE = "chunks.bin";
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private static volatile Long2ObjectOpenHashMap<long[]> regions;
    private static final ConcurrentHashMap<Long, Set<String>> STARTS = new ConcurrentHashMap<>();
    private static final long READ_SECONDS = 20;
    public static final java.util.concurrent.atomic.LongAdder reads = new java.util.concurrent.atomic.LongAdder(), dropped = new java.util.concurrent.atomic.LongAdder();

    private static Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("countryroads").resolve(FILE);
    }

    /** The overworld's region folder (the 26.x world layout keeps dimensions apart; older ones keep the overworld in the world folder). */
    public static Path regionDir(MinecraftServer server) {
        Path root = server.getWorldPath(LevelResource.ROOT);
        for (Path p : new Path[] {root.resolve("region"), root.resolve("dimensions").resolve("minecraft").resolve("overworld").resolve("region")})
            if (Files.isDirectory(p)) return p;
        return null;
    }

    /** Server starting: load the snapshot, or take it when the world is new to the mod (fresh: no countryroads.json yet) and already has chunks. */
    public static void start(MinecraftServer server, boolean fresh, int revision) {
        regions = null;
        STARTS.clear();
        if (revision < 7) return;
        Path f = file(server);
        try {
            if (fresh && !Files.isRegularFile(f)) {
                Long2ObjectOpenHashMap<long[]> snap = scan(server);
                if (snap != null && !snap.isEmpty()) {
                    write(f, snap);
                    CountryRoads.LOG.info("Country Roads: this world already had chunks ({} region files); villages its chunks do not hold get no roads", snap.size());
                }
            }
            if (Files.isRegularFile(f)) regions = read(f);
        } catch (Exception e) {
            CountryRoads.LOG.warn("Country Roads: old-chunk list unreadable, roads follow the prediction alone: {}", e.toString());
        }
    }

    public static void stop() {
        regions = null;
        STARTS.clear();
    }

    private static Long2ObjectOpenHashMap<long[]> scan(MinecraftServer server) throws java.io.IOException {
        Path dir = regionDir(server);
        if (dir == null) return null;
        Long2ObjectOpenHashMap<long[]> out = new Long2ObjectOpenHashMap<>();
        try (var files = Files.list(dir)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                Matcher m = REGION.matcher(p.getFileName().toString());
                if (!m.matches()) continue;
                ByteBuffer header = ByteBuffer.allocate(4096);
                try (FileChannel ch = FileChannel.open(p, StandardOpenOption.READ)) {
                    while (header.hasRemaining() && ch.read(header) > 0) {
                        // fills
                    }
                }
                if (header.hasRemaining()) continue;
                header.flip();
                long[] bits = new long[16];
                boolean any = false;
                for (int i = 0; i < 1024; i++)
                    if (header.getInt(i * 4) != 0) {
                        bits[i >> 6] |= 1L << (i & 63);
                        any = true;
                    }
                if (any) out.put(ChunkPos.pack(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))), bits);
            }
        }
        return out;
    }

    private static void write(Path f, Long2ObjectOpenHashMap<long[]> snap) throws java.io.IOException {
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling(FILE + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(tmp)))) {
            out.writeInt(snap.size());
            for (var e : snap.long2ObjectEntrySet()) {
                out.writeInt(ChunkPos.getX(e.getLongKey()));
                out.writeInt(ChunkPos.getZ(e.getLongKey()));
                for (long w : e.getValue()) out.writeLong(w);
            }
        }
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
    }

    private static Long2ObjectOpenHashMap<long[]> read(Path f) throws java.io.IOException {
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(f)))) {
            int n = in.readInt();
            Long2ObjectOpenHashMap<long[]> out = new Long2ObjectOpenHashMap<>(n);
            for (int i = 0; i < n; i++) {
                int x = in.readInt(), z = in.readInt();
                long[] bits = new long[16];
                for (int j = 0; j < 16; j++) bits[j] = in.readLong();
                out.put(ChunkPos.pack(x, z), bits);
            }
            return out;
        }
    }

    /** The chunk was in the world's files when the mod first saw it. */
    public static boolean had(ChunkPos c) {
        var r = regions;
        if (r == null) return false;
        long[] bits = r.get(ChunkPos.pack(c.x() >> 5, c.z() >> 5));
        if (bits == null) return false;
        int i = (c.x() & 31) + ((c.z() & 31) << 5);
        return (bits[i >> 6] & (1L << (i & 63))) != 0;
    }

    public static boolean active() {
        return regions != null;
    }

    /**
     * True when the chunk was in the world's files and its saved structure starts do not hold this structure (a village the
     * prediction wants there never generated). Off the server and generation threads only: it waits for the region read.
     * An unreadable chunk or file is not a verdict: false.
     */
    public static boolean missing(ServerLevel level, String structureId, ChunkPos c) {
        if (!had(c)) return false;
        Set<String> starts = STARTS.get(c.pack());
        if (starts == null) {
            starts = load(level, c);
            if (starts == null) return false;
            STARTS.putIfAbsent(c.pack(), starts);
        }
        boolean gone = !starts.contains(structureId);
        if (gone) dropped.increment();
        return gone;
    }

    /** Ids of the valid starts the chunk's file holds; null when unreadable (or too old a format to read here). */
    private static Set<String> load(ServerLevel level, ChunkPos c) {
        try {
            reads.increment();
            CollectFields fields = new CollectFields(new FieldSelector("structures", CompoundTag.TYPE, "starts"));
            level.getChunkSource().chunkScanner().scanChunk(c, fields).get(READ_SECONDS, TimeUnit.SECONDS);
            Tag result = fields.getResult();
            if (!(result instanceof CompoundTag root)) return null;
            var structures = NbtCompat.optCompound(root, "structures");
            if (structures.isEmpty()) return null;
            var starts = NbtCompat.optCompound(structures.get(), "starts");
            if (starts.isEmpty()) return null;
            Set<String> out = new java.util.HashSet<>();
            for (String key : NbtCompat.keys(starts.get())) {
                var start = NbtCompat.optCompound(starts.get(), key);
                if (start.isPresent() && !"INVALID".equals(NbtCompat.stringOr(start.get(), "id", ""))) out.add(key);
            }
            return out;
        } catch (Throwable t) {
            CountryRoads.LOG.warn("Country Roads: cannot read the saved structures of chunk {}: {}", c, t.toString());
            return null;
        }
    }
}
