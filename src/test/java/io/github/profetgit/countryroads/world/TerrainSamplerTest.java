package io.github.profetgit.countryroads.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

class TerrainSamplerTest {
    @Test
    void batchAndSingleColumnsAgree() {
        TerrainSampler batch = Overworld.sampler(12345), single = Overworld.sampler(12345);
        Random r = new Random(7);
        int land = 0;
        for (int i = 0; i < 300; i++) {
            int x = -120 + r.nextInt(257) - 128, z = 1916 + r.nextInt(257) - 128;
            TerrainSampler.Sample a = batch.sample(x, z), b = single.sampleColumn(x, z), c = single.sampleSparse(x, z);
            assertEquals(b, a, "batch vs column at " + x + "," + z);
            assertEquals(b, c, "sparse vs column at " + x + "," + z);
            assertTrue(a.ground() >= -64 && a.ground() < 320 && a.water() >= a.ground(), "sane " + a);
            if (!a.wet()) land++;
        }
        assertTrue(land > 50, "mostly land around the regression spot: " + land);
    }

    @Test
    void samplingIsDeterministic() {
        TerrainSampler a = Overworld.sampler(12345), b = Overworld.sampler(12345), other = Overworld.sampler(424242);
        int differ = 0;
        for (int i = 0; i < 64; i++) {
            int x = i * 97 - 3000, z = i * 53 + 1000;
            assertEquals(a.sample(x, z), b.sample(x, z));
            if (!a.sample(x, z).equals(other.sample(x, z))) differ++;
        }
        assertTrue(differ > 32, "another seed gives other terrain: " + differ);
    }
}
