package io.github.profetgit.countryroads.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ColumnStoreTest {
    @TempDir
    Path dir;

    @Test
    void samplesSurviveAReopenAndPackExactly() {
        TerrainSampler terrain = Overworld.sampler(12345);
        long fp = terrain.fingerprint();
        assertEquals(fp, Overworld.sampler(12345).fingerprint(), "fingerprint is stable");
        ColumnStore a = ColumnStore.open(dir, fp);
        java.util.Map<Long, TerrainSampler.Sample> want = new java.util.HashMap<>();
        for (int i = 0; i < 400; i++) {
            int x = -3000 + i * 37, z = 1900 - (i % 50) * 515;   // spans many 512-block regions, negative coordinates too
            TerrainSampler.Sample s = terrain.sample(x, z);
            assertEquals(s, ColumnStore.unpack(ColumnStore.pack(s)));
            a.put(x, z, s);
            want.put(((long) x << 32) ^ (z & 0xffffffffL), s);
        }
        a.put(5, 5, new TerrainSampler.Sample(-64, 319, true, true));
        a.flush();
        ColumnStore b = ColumnStore.open(dir, fp);
        for (var e : want.entrySet()) assertEquals(e.getValue(), b.get((int) (e.getKey() >> 32), (int) (long) e.getKey()));
        assertEquals(new TerrainSampler.Sample(-64, 319, true, true), b.get(5, 5));
        assertNull(b.get(123456, 654321));
    }

    @Test
    void otherTerrainEmptiesTheStore() throws Exception {
        ColumnStore a = ColumnStore.open(dir, 1);
        a.put(10, 10, new TerrainSampler.Sample(70, 70, false, false));
        a.flush();
        assertEquals(1, Files.list(dir).filter(p -> p.toString().endsWith(".bin")).count());
        ColumnStore b = ColumnStore.open(dir, 2);
        assertNull(b.get(10, 10));
        assertEquals(0, Files.list(dir).filter(p -> p.toString().endsWith(".bin")).count());
    }

    @Test
    void samplerReadsAndFillsTheStore() {
        TerrainSampler a = Overworld.sampler(12345);
        ColumnStore store = ColumnStore.open(dir, a.fingerprint());
        a.useStore(store);
        TerrainSampler.Sample real = a.sample(-120, 1916);
        assertEquals(real, store.get(-120, 1916), "a computed column is stored");
        store.put(-121, 1916, new TerrainSampler.Sample(99, 99, false, false));
        TerrainSampler b = Overworld.sampler(12345);
        b.useStore(store);
        assertEquals(new TerrainSampler.Sample(99, 99, false, false), b.sample(-121, 1916), "a stored column is read, not recomputed");
    }
}
