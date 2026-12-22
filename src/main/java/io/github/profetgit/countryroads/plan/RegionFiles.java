package io.github.profetgit.countryroads.plan;

import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.server.level.ServerLevel;

/** The overworld's region files (512 x 512 blocks, the same grid as the planner's regions). */
final class RegionFiles {
    private RegionFiles() {}

    /** Every one of the region's 1024 chunks is saved already: no new chunk there will ask for a road plan. */
    static boolean full(ServerLevel level, int rx, int rz) {
        Path dir = io.github.profetgit.countryroads.world.OldChunks.regionDir(level.getServer());
        if (dir == null) return false;
        Path f = dir.resolve("r." + rx + "." + rz + ".mca");
        if (!Files.isRegularFile(f)) return false;
        try (RandomAccessFile in = new RandomAccessFile(f.toFile(), "r")) {
            if (in.length() < 4096) return false;
            byte[] head = new byte[4096];
            in.readFully(head);
            for (int i = 0; i < 4096; i += 4) if ((head[i] | head[i + 1] | head[i + 2] | head[i + 3]) == 0) return false;
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }
}
