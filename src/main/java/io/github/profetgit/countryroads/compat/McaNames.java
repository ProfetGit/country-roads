package io.github.profetgit.countryroads.compat;

import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.plan.RoadNetwork;
import io.github.profetgit.countryroads.world.VillageOracle;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

/**
 * MCA Reborn (mod id "mca"): its villages get the names our signposts carry. Signposts are carved when the land
 * generates, but MCA makes a village only later, once its villagers find their beds, and names it at random then. So
 * the sign cannot wait for MCA's name; instead, when MCA makes a village at one of the villages we predicted, it is
 * given the sign's name. Villages MCA had before (and villages the player names afterwards) are left alone. Revision 4
 * worlds only. Reflection only: MCA is never a build dependency.
 */
public final class McaNames {
    private static final String[] PACKAGES = {"net.conczin.mca", "net.mca", "forge.net.mca", "fabric.net.mca", "quilt.net.mca"};
    /** How far an MCA village's centre may be from the village start we predicted. */
    private static final int NEAR = 96;
    private static final String FILE = "countryroads_mca.json";

    private static boolean failed;
    private static Method get, getId, getName, setName, getCenter;
    private static State state;
    private static final Set<Integer> pending = ConcurrentHashMap.newKeySet();

    private McaNames() {}

    /** Saved per world: villages MCA had when we first looked, and the ones handled since. */
    private static final class State {
        int baseline = Integer.MIN_VALUE;
        java.util.TreeSet<Integer> handled = new java.util.TreeSet<>();
        transient Path file;
    }

    public static boolean on() {
        return !failed && CountryRoads.modLoaded.test("mca") && io.github.profetgit.countryroads.Config.get().mcaVillageNames
            && io.github.profetgit.countryroads.Config.world().revision >= 4;
    }

    private static boolean resolve() {
        if (get != null) return true;
        ClassLoader[] loaders = {Thread.currentThread().getContextClassLoader(), McaNames.class.getClassLoader()};
        for (String p : PACKAGES)
            for (ClassLoader cl : loaders) {
                try {
                    Class<?> manager = Class.forName(p + ".server.world.data.VillageManager", false, cl);
                    Class<?> village = Class.forName(p + ".server.world.data.Village", false, cl);
                    for (Method m : manager.getMethods())
                        if (m.getName().equals("get") && m.getParameterCount() == 1 && java.lang.reflect.Modifier.isStatic(m.getModifiers())
                            && m.getParameterTypes()[0].isAssignableFrom(ServerLevel.class)) get = m;
                    getId = village.getMethod("getId");
                    getName = village.getMethod("getName");
                    setName = village.getMethod("setName", String.class);
                    getCenter = village.getMethod("getCenter");
                    if (get != null) {
                        CountryRoads.LOG.info("Country Roads: MCA Reborn villages take the signpost names ({})", p);
                        return true;
                    }
                } catch (ReflectiveOperationException | LinkageError ignored) {
                }
            }
        failed = true;
        CountryRoads.LOG.warn("Country Roads: MCA Reborn is loaded but its villages could not be found; its village names stay its own");
        return false;
    }

    public static void stopped() {
        state = null;
        pending.clear();
    }

    /** Every 5 s on the server thread: MCA villages not yet seen. The lookup runs on a planner thread, the rename back here. */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 100 != 37 || !on()) return;
        ServerLevel level = server.overworld();
        RoadNetwork net = RoadNetwork.get(level);
        if (net == null || !resolve()) return;
        try {
            State s = state(server);
            Iterable<?> villages = (Iterable<?>) get.invoke(null, level);
            boolean first = s.baseline == Integer.MIN_VALUE, dirty = first;
            int max = -1;
            for (Object v : villages) {
                int id = (Integer) getId.invoke(v);
                max = Math.max(max, id);
                if (first || s.handled.contains(id) || id <= s.baseline || pending.contains(id)) continue;
                net.minecraft.core.Vec3i c = (net.minecraft.core.Vec3i) getCenter.invoke(v);
                if (c.getX() == 0 && c.getY() == 0 && c.getZ() == 0) continue;  // no buildings yet: its box is still empty
                pending.add(id);
                java.util.concurrent.CompletableFuture.supplyAsync(() -> nameAt(net, c.getX(), c.getZ()), RoadNetwork.executor()).whenComplete((name, err) ->
                    server.execute(() -> {
                        pending.remove(id);
                        if (state != s) return;
                        try {
                            if (err == null && name != null) {
                                String old = (String) getName.invoke(v);
                                setName.invoke(v, name);
                                CountryRoads.LOG.info("CR-MCA village {} at {},{}: {} -> {}", id, c.getX(), c.getZ(), old, name);
                            } else if (err == null) CountryRoads.LOG.info("CR-MCA village {} at {},{}: no predicted village near, keeps its name", id, c.getX(), c.getZ());
                            s.handled.add(id);
                            save(s);
                        } catch (ReflectiveOperationException e) {
                            CountryRoads.LOG.warn("Country Roads: renaming MCA village {} failed ({})", id, e.toString());
                        }
                    }));
            }
            if (first) s.baseline = max;
            if (dirty) save(s);
        } catch (ReflectiveOperationException | RuntimeException e) {
            failed = true;
            CountryRoads.LOG.warn("Country Roads: reading MCA Reborn villages failed, its village names stay its own ({})", e.toString());
        }
    }

    /** Dev: every MCA village with its name, centre and the signpost name we predict there (CR-MCA-VILLAGE, CR-MCA count). */
    public static void dump(MinecraftServer server) {
        ServerLevel level = server.overworld();
        RoadNetwork net = RoadNetwork.get(level);
        if (!CountryRoads.modLoaded.test("mca") || net == null || !resolve()) {
            CountryRoads.LOG.info("CR-MCA off (mod " + CountryRoads.modLoaded.test("mca") + ", network " + (net != null) + ")");
            return;
        }
        int n = 0, same = 0;
        try {
            for (Object v : (Iterable<?>) get.invoke(null, level)) {
                net.minecraft.core.Vec3i c = (net.minecraft.core.Vec3i) getCenter.invoke(v);
                String ours = nameAt(net, c.getX(), c.getZ()), theirs = (String) getName.invoke(v);
                n++;
                if (theirs.equals(ours)) same++;
                CountryRoads.LOG.info("CR-MCA-VILLAGE id=" + getId.invoke(v) + " name=" + theirs + " centre=" + c.getX() + "," + c.getY() + "," + c.getZ() + " sign=" + ours);
            }
        } catch (ReflectiveOperationException e) {
            CountryRoads.LOG.warn("CR-MCA dump failed " + e);
        }
        State s = state;
        CountryRoads.LOG.info("CR-MCA villages=" + n + " sameAsSign=" + same + " on=" + on() + " baseline=" + (s == null ? "-" : s.baseline));
    }

    /** Our signpost name for the predicted village nearest to (x, z), or null when none is within NEAR. */
    static String nameAt(RoadNetwork net, int x, int z) {
        VillageOracle.Village best = null;
        long bd = (long) NEAR * NEAR;
        for (var v : net.oracle.find((x - NEAR) >> 4, (z - NEAR) >> 4, (x + NEAR) >> 4, (z + NEAR) >> 4)) {
            long dx = v.pos().getX() - x, dz = v.pos().getZ() - z, d = dx * dx + dz * dz;
            if (d <= bd) {
                bd = d;
                best = v;
            }
        }
        return best == null ? null : net.villageName(best);
    }

    private static State state(MinecraftServer server) {
        if (state != null) return state;
        Path f = server.getWorldPath(LevelResource.ROOT).resolve(FILE);
        State s = null;
        try {
            if (Files.isRegularFile(f)) s = new com.google.gson.Gson().fromJson(Files.readString(f), State.class);
        } catch (Exception e) {
            CountryRoads.LOG.warn("Country Roads: cannot read {} ({})", f, e.toString());
        }
        if (s == null) s = new State();
        if (s.handled == null) s.handled = new java.util.TreeSet<>();
        s.file = f;
        return state = s;
    }

    private static void save(State s) {
        try {
            Files.writeString(s.file, new com.google.gson.Gson().toJson(s));
        } catch (Exception e) {
            CountryRoads.LOG.warn("Country Roads: cannot write {} ({})", s.file, e.toString());
        }
    }
}
