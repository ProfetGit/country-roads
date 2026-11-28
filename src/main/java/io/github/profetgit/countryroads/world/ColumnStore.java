package io.github.profetgit.countryroads.world;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Terrain samples kept with the world (data/countryroads/columns/r.X.Z.bin, one file per 512-block region), so a road
 * planned again after a restart reads its columns instead of recomputing them: the column reads are nearly all of a
 * plan's time under terrain mods (minutes per road with Tectonic and Terralith). A sample is a pure function of the
 * world's generator, so the plans and the roads are the same as with fresh samples. A few fixed probe columns are
 * compared when the store opens; any difference (another mod list, another generator) empties it. Regions are loaded
 * when a plan first reads them, at most {@link #LOADED} at a time. -Dcountryroads.columnStore=false = off.
 */
public final class ColumnStore {
    public static final boolean ON = !"false".equals(System.getProperty("countryroads.columnStore"));
    private static final int VERSION = 1, LOADED = 48, ENTRY = 13;
    private static final long NONE = Long.MIN_VALUE;

    private final Path dir;
    private final Map<Long, Region> regions = new LinkedHashMap<>(64, 0.75f, true);
    public final java.util.concurrent.atomic.AtomicLong hits = new java.util.concurrent.atomic.AtomicLong(), stored = new java.util.concurrent.atomic.AtomicLong();

    private static final class Region {
        final Long2LongOpenHashMap values = new Long2LongOpenHashMap();
        final LongArrayList fresh = new LongArrayList();
        Region() {
            values.defaultReturnValue(NONE);
        }
    }

    private ColumnStore(Path dir) {
        this.dir = dir;
    }

    /** Opens the store in dir, emptied first when its probe fingerprint differs from this one (or it has none). */
    public static ColumnStore open(Path dir, long fingerprint) {
        try {
            Files.createDirectories(dir);
            Path meta = dir.resolve("meta.txt");
            String want = "version=" + VERSION + " fingerprint=" + Long.toHexString(fingerprint);
            String have = Files.isRegularFile(meta) ? Files.readString(meta).trim() : "";
            if (!want.equals(have)) {
                try (var files = Files.list(dir)) {
                    for (Path f : (Iterable<Path>) files::iterator) if (f.getFileName().toString().endsWith(".bin")) Files.delete(f);
                }
                if (!have.isEmpty()) io.github.profetgit.countryroads.CountryRoads.LOG.info("Country Roads: saved terrain columns are for other terrain ({} != {}), starting over", have, want);
                Files.writeString(meta, want + "\n");
            }
            return new ColumnStore(dir);
        } catch (IOException e) {
            io.github.profetgit.countryroads.CountryRoads.LOG.warn("Country Roads: no terrain column store in {}: {}", dir, e.toString());
            return null;
        }
    }

    static long pack(TerrainSampler.Sample s) {
        return ((long) (s.ground() & 0xffff) << 18) | ((long) (s.water() & 0xffff) << 2) | (s.ocean() ? 2 : 0) | (s.river() ? 1 : 0);
    }

    static TerrainSampler.Sample unpack(long v) {
        return new TerrainSampler.Sample((short) (v >>> 18), (short) (v >>> 2), (v & 2) != 0, (v & 1) != 0);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    /** The saved sample of this column, or null. */
    public TerrainSampler.Sample get(int x, int z) {
        Region r = region(x >> 9, z >> 9);
        long v;
        synchronized (r) {
            v = r.values.get(key(x, z));
        }
        if (v == NONE) return null;
        hits.incrementAndGet();
        return unpack(v);
    }

    public void put(int x, int z, TerrainSampler.Sample s) {
        Region r = region(x >> 9, z >> 9);
        long k = key(x, z), v = pack(s);
        synchronized (r) {
            if (r.values.put(k, v) == NONE) {
                r.fresh.add(k);
                r.fresh.add(v);
            }
        }
        stored.incrementAndGet();
    }

    private Region region(int rx, int rz) {
        long rk = key(rx, rz);
        Region r, evicted = null;
        long evictedKey = 0;
        synchronized (regions) {
            r = regions.get(rk);
            if (r != null) return r;
            r = new Region();
            regions.put(rk, r);
            if (regions.size() > LOADED) {
                var it = regions.entrySet().iterator();
                var e = it.next();
                evictedKey = e.getKey();
                evicted = e.getValue();
                it.remove();
            }
        }
        if (evicted != null) write((int) (evictedKey >> 32), (int) evictedKey, evicted);
        synchronized (r) {
            read(rx, rz, r);
        }
        return r;
    }

    private Path file(int rx, int rz) {
        return dir.resolve("r." + rx + "." + rz + ".bin");
    }

    private void read(int rx, int rz, Region r) {
        Path f = file(rx, rz);
        if (!Files.isRegularFile(f)) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(f), 1 << 16))) {
            while (true) {
                int x = in.readInt(), z = in.readInt();
                short g = in.readShort(), w = in.readShort();
                byte flags = in.readByte();
                r.values.put(key(x, z), ((long) (g & 0xffff) << 18) | ((long) (w & 0xffff) << 2) | (flags & 3));
            }
        } catch (EOFException e) {
            // end of file (a torn last entry is dropped)
        } catch (IOException e) {
            io.github.profetgit.countryroads.CountryRoads.LOG.warn("Country Roads: terrain columns {} unreadable: {}", f, e.toString());
        }
    }

    /** Appends a region's new samples to its file. */
    private void write(int rx, int rz, Region r) {
        long[] fresh;
        synchronized (r) {
            if (r.fresh.isEmpty()) return;
            fresh = r.fresh.toLongArray();
            r.fresh.clear();
        }
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file(rx, rz),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND), Math.max(4096, fresh.length / 2 * ENTRY)))) {
            for (int i = 0; i < fresh.length; i += 2) {
                long k = fresh[i], v = fresh[i + 1];
                out.writeInt((int) (k >> 32));
                out.writeInt((int) k);
                out.writeShort((short) (v >>> 18));
                out.writeShort((short) (v >>> 2));
                out.writeByte((int) (v & 3));
            }
        } catch (IOException e) {
            io.github.profetgit.countryroads.CountryRoads.LOG.warn("Country Roads: could not save terrain columns {}: {}", file(rx, rz), e.toString());
        }
    }

    /** Writes every loaded region's new samples (server stop, periodic saves). */
    public void flush() {
        Map<Long, Region> copy;
        synchronized (regions) {
            copy = new LinkedHashMap<>(regions);
        }
        for (var e : copy.entrySet()) write((int) (e.getKey() >> 32), (int) (long) e.getKey(), e.getValue());
    }
}
