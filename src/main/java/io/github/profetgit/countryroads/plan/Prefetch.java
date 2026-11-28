package io.github.profetgit.countryroads.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Twice a second, asks the road network to plan ahead of the players (see {@link RoadNetwork#prefetch}). */
public final class Prefetch {
    /** Dev viewers (test walkers): {x, z, vx, vz}. */
    public static final List<double[]> EXTRA = new CopyOnWriteArrayList<>();

    private Prefetch() {}

    public static void tick(MinecraftServer server) {
        ServerLevel level = server.overworld();
        List<ServerPlayer> ps = level.players();
        long[] at = new long[ps.size() + EXTRA.size()];
        int k = 0;
        for (ServerPlayer p : ps) at[k++] = net.minecraft.world.level.ChunkPos.pack((int) Math.floor(p.getX()) >> 4, (int) Math.floor(p.getZ()) >> 4);
        for (double[] v : EXTRA) if (k < at.length) at[k++] = net.minecraft.world.level.ChunkPos.pack((int) Math.floor(v[0]) >> 4, (int) Math.floor(v[1]) >> 4);
        if (k < at.length) at = java.util.Arrays.copyOf(at, k);
        RoadNetwork.players = at;
        if (server.getTickCount() % 6000 == 0) java.util.concurrent.CompletableFuture.runAsync(() -> {
            io.github.profetgit.countryroads.world.TerrainSampler.flushAll();
            RoadGate.save();
        });
        if (!RoadNetwork.PREFETCH_ON || server.getTickCount() % 10 != 0) return;
        RoadNetwork n = RoadNetwork.get(level);
        if (n == null) return;
        List<double[]> viewers = new ArrayList<>(EXTRA);
        for (ServerPlayer p : level.players()) {
            Vec3 v = p.getDeltaMovement();
            viewers.add(new double[]{p.getX(), p.getZ(), v.x * 20, v.z * 20});
        }
        n.prefetch(viewers);
    }
}
