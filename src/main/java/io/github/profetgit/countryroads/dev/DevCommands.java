package io.github.profetgit.countryroads.dev;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.world.TerrainSampler;
import io.github.profetgit.countryroads.world.VillageOracle;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

public final class DevCommands {
    /** Whose slabs `slabify` lays (the test mod's by default). */
    private static final String SLAB_NS = System.getProperty("countryroads.slabNs", "slabtest");
    /** Tick-sliced dev jobs; each returns true when finished. Run one per server tick so chunks can unload. */
    private static final java.util.ArrayDeque<java.util.function.BooleanSupplier> TASKS = new java.util.ArrayDeque<>();

    private DevCommands() {}

    public static void tick() {
        var task = TASKS.peek();
        if (task != null && task.getAsBoolean()) TASKS.poll();
    }

    private static java.util.List<java.util.function.BooleanSupplier> capture;

    public static void queue(java.util.function.BooleanSupplier task) {
        if (capture != null) capture.add(task);
        else TASKS.add(task);
    }

    /** Runs a command body now and returns the tasks it queued as one task, to run in its caller's turn instead of last. */
    static java.util.function.BooleanSupplier inline(Runnable body) {
        var mine = new java.util.ArrayList<java.util.function.BooleanSupplier>();
        capture = mine;
        try {
            body.run();
        } finally {
            capture = null;
        }
        return () -> {
            while (!mine.isEmpty()) {
                if (!mine.getFirst().getAsBoolean()) return false;
                mine.removeFirst();
            }
            return true;
        };
    }

    public static boolean busy() {
        return !TASKS.isEmpty();
    }

    /** Distance from (x, z) to the nearest planned open road column (plans within 832 blocks; waits for them). */
    private static int nearRoad(CommandSourceStack src, int x, int z) {
        var level = src.getLevel();
        var n = io.github.profetgit.countryroads.plan.RoadNetwork.get(level);
        if (n == null) return 0;
        java.util.Set<io.github.profetgit.countryroads.plan.Edge> edges = new java.util.LinkedHashSet<>();
        for (int rx = (x - 832) >> 9; rx <= (x + 832) >> 9; rx++)
            for (int rz = (z - 832) >> 9; rz <= (z + 832) >> 9; rz++) edges.addAll(n.edgesInRegion(rx, rz));
        java.util.List<java.util.concurrent.CompletableFuture<io.github.profetgit.countryroads.plan.EdgePlan>> fs = new java.util.ArrayList<>();
        for (var e : edges) fs.add(n.plan(e));
        queue(() -> {
            for (var f : fs) if (!f.isDone()) return false;
            double best = Double.MAX_VALUE;
            int bx = 0, bz = 0;
            for (var f : fs) {
                var p = f.join();
                if (p == null) continue;
                for (int i = 0; i < p.length(); i++) {
                    if (p.kind[i] == io.github.profetgit.countryroads.plan.EdgePlan.TUNNEL) continue;
                    double dd = Math.hypot(p.x[i] - x, p.z[i] - z);
                    if (dd < best) {
                        best = dd;
                        bx = (int) Math.floor(p.x[i]);
                        bz = (int) Math.floor(p.z[i]);
                    }
                }
            }
            CountryRoads.LOG.info("CR-NEARROAD " + x + "," + z + " dist=" + (int) best + " at=" + bx + "," + bz + " edges=" + fs.size());
            return true;
        });
        return 1;
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("countryroads")
            .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
            .then(Commands.literal("villages")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 20000)).executes(DevCommands::villages)))
            .then(Commands.literal("mca")
                .then(Commands.argument("seconds", IntegerArgumentType.integer(0, 3600)).executes(c -> {
                    long until = System.currentTimeMillis() + IntegerArgumentType.getInteger(c, "seconds") * 1000L;
                    var server = c.getSource().getServer();
                    TASKS.add(() -> {
                        if (System.currentTimeMillis() < until) return false;
                        io.github.profetgit.countryroads.compat.McaNames.dump(server);
                        return true;
                    });
                    return 1;
                })))
            .then(Commands.literal("roadgone")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 512)).executes(c -> roadGone(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("destinations")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 8000)).executes(DevCommands::destinations)))
            .then(Commands.literal("oraclecheck")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(DevCommands::oracleCheck)))
            .then(Commands.literal("pregen")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> RoadChecks.pregen(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("ugly")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> UglyCheck.run(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("check")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> RoadChecks.check(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("streams")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> StreamCheck.run(c.getSource(), IntegerArgumentType.getInteger(c, "radius"), 0))
                    .then(Commands.argument("ticks", IntegerArgumentType.integer(0, 12000)).executes(c -> StreamCheck.run(c.getSource(), IntegerArgumentType.getInteger(c, "radius"), IntegerArgumentType.getInteger(c, "ticks"))))))
            .then(Commands.literal("structcheck")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> StructCheck.run(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("roads")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 8000)).executes(c -> RoadChecks.roads(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("savedbamboo")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 1000)).executes(c -> SavedScan.bamboo(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("walk")
                .then(Commands.argument("dx", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg()).then(Commands.argument("dz", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg())
                    .then(Commands.argument("speed", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(1, 200)).then(Commands.argument("seconds", IntegerArgumentType.integer(5, 3600))
                        .executes(c -> LatencyCheck.walk(c.getSource(), com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "dx"), com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "dz"),
                            com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "speed"), IntegerArgumentType.getInteger(c, "seconds"))))))))
            .then(Commands.literal("respawn")
                .then(Commands.argument("delay", IntegerArgumentType.integer(0, 3600)).then(Commands.argument("radius", IntegerArgumentType.integer(0, 16))
                    .executes(c -> LatencyCheck.respawn(c.getSource(), IntegerArgumentType.getInteger(c, "delay"), IntegerArgumentType.getInteger(c, "radius"))))))
            .then(Commands.literal("latency")
                .then(Commands.argument("radius", IntegerArgumentType.integer(0, 16)).executes(c -> LatencyCheck.latency(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("network")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 8000)).executes(c -> NetworkCheck.network(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("roadbiomes")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 8000)).executes(c -> RoadChecks.roadBiomes(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("shots")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> {
                    CommandSourceStack src = c.getSource();
                    int r = IntegerArgumentType.getInteger(c, "radius");
                    queue(() -> {
                        RoadChecks.shots(src, r);
                        return true;
                    });
                    return 1;
                })))
            .then(Commands.literal("cuts")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> CutCheck.cuts(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("streets")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> StreetChecks.streets(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("streetsnap")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> StreetChecks.snap(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("docks")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> StreetChecks.docks(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("streettops")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> {
                        var src = c.getSource();
                        int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z");
                        queue(() -> {
                            if (io.github.profetgit.countryroads.retro.Retrofit.busy()) return false;
                            StreetChecks.tops(src, x, z);
                            return true;
                        });
                        return 1;
                    }))))
            .then(Commands.literal("roadspeed")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> StreetChecks.roadSpeed(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"))))))
            .then(Commands.literal("decor")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> RoadChecks.decor(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("props")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> PropChecks.props(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("fields")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> FieldChecks.fields(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("digtest").executes(c -> RoadChecks.digtest(c.getSource())))
            .then(Commands.literal("perks")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> RoadChecks.perks(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))))
            .then(Commands.literal("inhabit")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> {
                        var level = c.getSource().getLevel();
                        int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z");
                        var chunk = level.getChunk(x >> 4, z >> 4);
                        chunk.setInhabitedTime(io.github.profetgit.countryroads.retro.Retrofit.LIVED_IN * 2);
                        CountryRoads.LOG.info("CR-INHABIT chunk " + (x >> 4) + "," + (z >> 4));
                        return 1;
                    }))))
            .then(Commands.literal("box")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("y", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .then(Commands.argument("r", IntegerArgumentType.integer(1, 8)).then(Commands.argument("dy", IntegerArgumentType.integer(1, 16))
                    .executes(c -> {
                        var level = c.getSource().getLevel();
                        int x = IntegerArgumentType.getInteger(c, "x"), y = IntegerArgumentType.getInteger(c, "y"), z = IntegerArgumentType.getInteger(c, "z");
                        int r = IntegerArgumentType.getInteger(c, "r"), dy = IntegerArgumentType.getInteger(c, "dy");
                        // one line per layer, top down: rows of z, columns of x; legend after
                        java.util.Map<String, Character> legend = new java.util.LinkedHashMap<>();
                        String keys = ".abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
                        var m = io.github.profetgit.countryroads.plan.RoadNetwork.get(level).mask(x >> 4, z >> 4);
                        StringBuilder out = new StringBuilder("CR-BOX " + x + "," + y + "," + z + " r=" + r);
                        for (int yy = y + dy; yy >= y - dy; yy--) {
                            out.append("\nCR-BOX y=").append(yy).append(" ");
                            for (int zz = z - r; zz <= z + r; zz++) {
                                out.append(zz == z - r ? "" : "|");
                                for (int xx = x - r; xx <= x + r; xx++) {
                                    var st = level.getBlockState(new net.minecraft.core.BlockPos(xx, yy, zz));
                                    String id = st.isAir() ? "air" : st.getBlock().getDescriptionId().replace("block.minecraft.", "");
                                    Character ch = legend.get(id);
                                    if (ch == null) {
                                        ch = keys.charAt(Math.min(keys.length() - 1, legend.size()));
                                        legend.put(id, ch);
                                    }
                                    out.append(ch);
                                }
                            }
                        }
                        out.append("\nCR-BOX legend ").append(legend);
                        StringBuilder ins = new StringBuilder("\nCR-BOX in(z rows) ");
                        var n = io.github.profetgit.countryroads.plan.RoadNetwork.get(level);
                        for (int zz = z - r; zz <= z + r; zz++) {
                            ins.append(zz == z - r ? "" : "|");
                            for (int xx = x - r; xx <= x + r; xx++) {
                                var mm = n.mask(xx >> 4, zz >> 4);
                                float v = mm.in[io.github.profetgit.countryroads.plan.ChunkMask.idx(xx & 15, zz & 15)];
                                ins.append(v == Float.NEGATIVE_INFINITY ? "_" : v >= 0 ? "R" : String.valueOf(Math.min(9, (int) -v)));
                            }
                        }
                        out.append(ins);
                        // which plan owns each column (letter), and per plan its s range here and the kinds around it
                        java.util.Map<io.github.profetgit.countryroads.plan.EdgePlan, float[]> plans = new java.util.LinkedHashMap<>();
                        StringBuilder pl = new StringBuilder("\nCR-BOX plan(z rows) ");
                        for (int zz = z - r; zz <= z + r; zz++) {
                            pl.append(zz == z - r ? "" : "|");
                            for (int xx = x - r; xx <= x + r; xx++) {
                                var mm = n.mask(xx >> 4, zz >> 4);
                                int ii = io.github.profetgit.countryroads.plan.ChunkMask.idx(xx & 15, zz & 15);
                                var pp = mm.plan[ii];
                                if (pp == null || !(mm.in[ii] > -1.5f)) {
                                    pl.append('.');
                                    continue;
                                }
                                float[] rr = plans.computeIfAbsent(pp, k -> new float[]{Float.MAX_VALUE, -Float.MAX_VALUE});
                                rr[0] = Math.min(rr[0], mm.s[ii]);
                                rr[1] = Math.max(rr[1], mm.s[ii]);
                                int pi = new java.util.ArrayList<>(plans.keySet()).indexOf(pp);
                                pl.append("ABCDEFGH".charAt(Math.min(7, pi)));
                            }
                        }
                        out.append(pl);
                        int pi = 0;
                        for (var e : plans.entrySet()) {
                            var pp = e.getKey();
                            int s0 = Math.max(0, (int) e.getValue()[0] - 14), s1 = Math.min(pp.length() - 1, (int) e.getValue()[1] + 14);
                            StringBuilder ks = new StringBuilder();
                            for (int q = s0; q <= s1; q++) ks.append("GCBWT".charAt(pp.kind[q]));
                            out.append("\nCR-BOX plan ").append("ABCDEFGH".charAt(Math.min(7, pi++))).append(' ')
                                .append(pp.edge.a().pos().getX()).append(',').append(pp.edge.a().pos().getZ()).append("->")
                                .append(pp.edge.b().pos().getX()).append(',').append(pp.edge.b().pos().getZ())
                                .append(" n=").append(pp.length()).append(" s=").append(e.getValue()[0]).append("..").append(e.getValue()[1])
                                .append(" kinds[").append(s0).append("..").append(s1).append("]=").append(ks);
                            StringBuilder sm = new StringBuilder("\nCR-BOX samples");
                            for (int q = s0; q <= s1; q++)
                                sm.append(String.format(java.util.Locale.ROOT, " %d:%.1f,%.1f,%.1f,%.2f%c", q, pp.x[q], pp.z[q], pp.y[q], pp.hw[q], "GCBWT".charAt(pp.kind[q])));
                            out.append(sm);
                        }
                        CountryRoads.LOG.info(out.toString());
                        return 1;
                    })))))))
            .then(Commands.literal("column")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> {
                        var level = c.getSource().getLevel();
                        int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z");
                        var n = io.github.profetgit.countryroads.plan.RoadNetwork.get(level);
                        var m = n.mask(x >> 4, z >> 4);
                        int i = io.github.profetgit.countryroads.plan.ChunkMask.idx(x & 15, z & 15);
                        int top = (int) Math.floor(m.surface(i));
                        var biome = level.getBiome(new net.minecraft.core.BlockPos(x, top, z));
                        StringBuilder sb = new StringBuilder("CR-COLUMN " + x + "," + z + " in=" + m.in[i] + " y=" + m.y[i] + " kind=" + m.kind[i]
                            + " s=" + m.s[i] + " ds=" + m.ds[i] + " slant=" + m.slant[i] + " t=" + m.tx[i] + "," + m.tz[i] + " o=" + m.ox[i] + "," + m.oz[i] + " runU=" + m.runU[i]
                            + " biome=" + biome.unwrapKey().map(k -> k.identifier().toString()).orElse("?") + " palette=" + io.github.profetgit.countryroads.paint.Palette.surface(biome).name() + " :");
                        for (int y = top + 4; y >= top - 8; y--)
                            sb.append(" ").append(y).append("=").append(level.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).getBlock().getDescriptionId().replace("block.minecraft.", ""));
                        CountryRoads.LOG.info(sb.toString());
                        return 1;
                    }))))
            .then(Commands.literal("testtown").executes(c -> TestTown.run(c.getSource(), 5))
                .then(Commands.literal("check").executes(c -> TestTown.check(c.getSource())))
                .then(Commands.literal("stake").then(Commands.argument("i", IntegerArgumentType.integer(0)).executes(c -> TestTown.stake(c.getSource(), IntegerArgumentType.getInteger(c, "i")))))
                .then(Commands.argument("half", IntegerArgumentType.integer(1, 8)).executes(c -> TestTown.run(c.getSource(), IntegerArgumentType.getInteger(c, "half")))))
            .then(Commands.literal("staketest")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false))
                    .then(Commands.literal("keep")
                        .executes(c -> StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), true)))
                    .then(Commands.literal("warm")
                        .executes(c -> StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false, Integer.MIN_VALUE, 0, StakeTest.WARM)))
                    .then(Commands.literal("door")
                        .executes(c -> {
                            StakeTest.doorMode = true;
                            return StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false, Integer.MIN_VALUE, 0, StakeTest.WARM);
                        }))
                    .then(Commands.literal("house")
                        .executes(c -> {
                            StakeTest.doorMode = true;
                            StakeTest.houseMode = 1;
                            return StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false, Integer.MIN_VALUE, 0, StakeTest.WARM);
                        }))
                    .then(Commands.literal("houseyard")
                        .executes(c -> {
                            StakeTest.doorMode = true;
                            StakeTest.houseMode = 2;
                            return StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false, Integer.MIN_VALUE, 0, StakeTest.WARM);
                        }))
                    .then(Commands.literal("housewalls")
                        .executes(c -> {
                            StakeTest.doorMode = true;
                            StakeTest.houseMode = 3;
                            return StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false, Integer.MIN_VALUE, 0, StakeTest.WARM);
                        }))
                    .then(Commands.literal("housesealed")
                        .executes(c -> {
                            StakeTest.doorMode = true;
                            StakeTest.houseMode = 4;
                            return StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false, Integer.MIN_VALUE, 0, StakeTest.WARM);
                        }))
                    .then(Commands.literal("doorkeep")
                        .executes(c -> {
                            StakeTest.doorMode = true;
                            StakeTest.commitMode = true;
                            return StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false, Integer.MIN_VALUE, 0, StakeTest.WARM);
                        }))
                    .then(Commands.literal("cancel")
                        .executes(c -> StakeTest.special(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), "cancel")))
                    .then(Commands.literal("multi")
                        .executes(c -> StakeTest.special(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), "multi")))
                    .then(Commands.literal("cold")
                        .executes(c -> StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false, Integer.MIN_VALUE, 0, StakeTest.COLD)))
                    .then(Commands.literal("via").then(Commands.argument("vx", IntegerArgumentType.integer()).then(Commands.argument("vz", IntegerArgumentType.integer())
                        .executes(c -> StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false,
                            IntegerArgumentType.getInteger(c, "vx"), IntegerArgumentType.getInteger(c, "vz")))
                        .then(Commands.literal("end").executes(c -> {
                            StakeTest.endMode = true;
                            return StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false,
                                IntegerArgumentType.getInteger(c, "vx"), IntegerArgumentType.getInteger(c, "vz"), StakeTest.WARM);
                        }))
                        .then(Commands.argument("wx", IntegerArgumentType.integer()).then(Commands.argument("wz", IntegerArgumentType.integer())
                            .executes(c -> {
                                StakeTest.via2 = new int[]{IntegerArgumentType.getInteger(c, "wx"), IntegerArgumentType.getInteger(c, "wz")};
                                return StakeTest.run(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false,
                                    IntegerArgumentType.getInteger(c, "vx"), IntegerArgumentType.getInteger(c, "vz"), StakeTest.WARM);
                            })))))))))
            .then(Commands.literal("notice")
                .then(Commands.argument("code", IntegerArgumentType.integer()).then(Commands.argument("a", IntegerArgumentType.integer()).then(Commands.argument("b", IntegerArgumentType.integer())
                    .then(Commands.argument("c", IntegerArgumentType.integer()).then(Commands.argument("free", com.mojang.brigadier.arguments.BoolArgumentType.bool())
                        .executes(c -> {
                            var n = new io.github.profetgit.countryroads.path.PathNotice(IntegerArgumentType.getInteger(c, "code"), IntegerArgumentType.getInteger(c, "a"),
                                IntegerArgumentType.getInteger(c, "b"), IntegerArgumentType.getInteger(c, "c"), com.mojang.brigadier.arguments.BoolArgumentType.getBool(c, "free"));
                            int sent = 0, players = 0;
                            for (var p : c.getSource().getServer().getPlayerList().getPlayers()) {
                                players++;
                                if (!io.github.profetgit.countryroads.path.PathNotice.CAN_SEND.test(p)) continue;
                                io.github.profetgit.countryroads.path.PathNotice.SEND.accept(p, n);
                                sent++;
                            }
                            CountryRoads.LOG.info("CR-NOTICE sent=" + sent + " players=" + players);
                            return 1;
                        })))))))
            .then(Commands.literal("slabify")
                .then(Commands.argument("radius", IntegerArgumentType.integer(4, 200))
                    .executes(c -> SlabCheck.slabify(c.getSource(), IntegerArgumentType.getInteger(c, "radius"), SLAB_NS, false))
                    .then(Commands.literal("carpet")
                        .executes(c -> SlabCheck.slabify(c.getSource(), IntegerArgumentType.getInteger(c, "radius"), SLAB_NS, true)))))
            .then(Commands.literal("patio")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> SlabCheck.patio(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), false))
                    .then(Commands.literal("check")
                        .executes(c -> SlabCheck.patio(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"), true))))))
            .then(Commands.literal("nearroad")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> nearRoad(c.getSource(), IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "z"))))))
            // road-design spike (2026-11-18), dev-only, never released: a flat comparison canvas, one straight
            // strip per style side by side, at the given origin corner (flattens its own canvas first). Runs
            // synchronously (not queue()'d) so a "shots" command right after it in the same batch never races it.
            .then(Commands.literal("stylestrips")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("y", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> {
                        int x = IntegerArgumentType.getInteger(c, "x"), y = IntegerArgumentType.getInteger(c, "y"), z = IntegerArgumentType.getInteger(c, "z");
                        var level = c.getSource().getLevel();
                        int xLo = StyleStrips.centerX(x, 0) - StyleStrips.MARGIN - 1, xHi = StyleStrips.centerX(x, StyleStrips.STYLES.length - 1) + StyleStrips.MARGIN + 1;
                        int zLo = z - 2, zHi = z + StyleStrips.LEN + 2;
                        for (int cx = (xLo >> 4) - 1; cx <= (xHi >> 4) + 1; cx++)
                            for (int cz = (zLo >> 4) - 1; cz <= (zHi >> 4) + 1; cz++) level.getChunk(cx, cz);
                        CountryRoads.LOG.info(StyleStrips.paint(level, x, y, z));
                        return 1;
                    })))))
            .then(Commands.literal("kittree")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .then(Commands.argument("dir", IntegerArgumentType.integer(0, 3)).executes(c -> {
                        int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z"), dr = IntegerArgumentType.getInteger(c, "dir");
                        var level = c.getSource().getLevel();
                        queue(() -> {
                            for (int cx = (x >> 4) - 3; cx <= (x >> 4) + 3; cx++)
                                for (int cz = (z >> 4) - 3; cz <= (z >> 4) + 3; cz++) level.getChunk(cx, cz);
                            io.github.profetgit.countryroads.CountryRoads.LOG.info(io.github.profetgit.countryroads.path.HousePaths.devKitTree(level, x, z, dr));
                            return true;
                        });
                        return 1;
                    })))))
            .then(Commands.literal("stakestate").executes(c -> {
                var server = c.getSource().getServer();
                var id = io.github.profetgit.countryroads.path.Stake.ID;
                boolean recipe;
                //? if >=1.21.2 {
                recipe = server.getRecipeManager().byKey(net.minecraft.resources.ResourceKey.create(Registries.RECIPE, id)).isPresent();
                //?} else {
                /*recipe = server.getRecipeManager().byKey(id).isPresent();
                *///?}
                var adv = net.minecraft.resources.Identifier.fromNamespaceAndPath(CountryRoads.ID, "recipes/surveyors_stake");
                boolean advancement;
                //? if >=1.21 {
                advancement = server.getAdvancements().get(adv) != null;
                //?} else {
                /*advancement = server.getAdvancements().getAdvancement(adv) != null;
                *///?}
                boolean hidden = new net.minecraft.world.item.ItemStack(io.github.profetgit.countryroads.path.Stake.ITEM)
                    .is(net.minecraft.tags.TagKey.create(Registries.ITEM, net.minecraft.resources.Identifier.fromNamespaceAndPath("c", "hidden_from_recipe_viewers")));
                CountryRoads.LOG.info("CR-STAKE-STATE enabled=" + io.github.profetgit.countryroads.Config.get().surveyorsStake
                    + " recipe=" + recipe + " advancement=" + advancement + " hidden=" + hidden);
                return 1;
            }))
            .then(Commands.literal("kitwoods").executes(c -> {
                io.github.profetgit.countryroads.CountryRoads.LOG.info(io.github.profetgit.countryroads.path.BridgeKit.woodCheck());
                return 1;
            }))
            .then(Commands.literal("capturebench")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .executes(c -> {
                        int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z");
                        var level = c.getSource().getLevel();
                        queue(() -> {
                            for (int cx = (x >> 4) - 8; cx <= (x >> 4) + 8; cx++)
                                for (int cz = (z >> 4) - 8; cz <= (z >> 4) + 8; cz++)
                                    if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                                        level.getChunkSource().addTicketWithRadius(net.minecraft.server.level.TicketType.PLAYER_LOADING, new net.minecraft.world.level.ChunkPos(cx, cz), 0);
                                        return false;
                                    }
                            CountryRoads.LOG.info(io.github.profetgit.countryroads.path.HousePaths.captureBench(level, x, z, 128));
                            CountryRoads.LOG.info(io.github.profetgit.countryroads.path.HousePaths.snapCheck(level, x, z, 120));
                            return true;
                        });
                        return 1;
                    }))))
            .then(Commands.literal("boresafe")
                .then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("z", IntegerArgumentType.integer())
                    .then(Commands.argument("d", IntegerArgumentType.integer(0, 3)).then(Commands.argument("len", IntegerArgumentType.integer(1, 64))
                        .executes(c -> {
                            int x = IntegerArgumentType.getInteger(c, "x"), z = IntegerArgumentType.getInteger(c, "z");
                            int dir = IntegerArgumentType.getInteger(c, "d"), len = IntegerArgumentType.getInteger(c, "len");
                            var level = c.getSource().getLevel();
                            queue(() -> {
                                for (int cx = (x >> 4) - 2; cx <= (x >> 4) + 2; cx++)
                                    for (int cz = (z >> 4) - 2; cz <= (z >> 4) + 5; cz++)
                                        if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                                            level.getChunkSource().addTicketWithRadius(net.minecraft.server.level.TicketType.PLAYER_LOADING, new net.minecraft.world.level.ChunkPos(cx, cz), 0);
                                            return false;
                                        }
                                CountryRoads.LOG.info(io.github.profetgit.countryroads.path.HousePaths.boreSafe(level, x, z, dir, len));
                                return true;
                            });
                            return 1;
                        }))))))
            .then(Commands.literal("surveyweight")
                .then(Commands.argument("w", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0, 5)).executes(c -> {
                    io.github.profetgit.countryroads.path.HousePaths.surveyWeight(com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, "w"));
                    return 1;
                })))
            .then(Commands.literal("borecost")
                .then(Commands.argument("per", IntegerArgumentType.integer(0, 200)).then(Commands.argument("fixed", IntegerArgumentType.integer(0, 1000)).executes(c -> {
                    io.github.profetgit.countryroads.path.HousePaths.boreCost(IntegerArgumentType.getInteger(c, "per"), IntegerArgumentType.getInteger(c, "fixed"));
                    return 1;
                }))))
            .then(Commands.literal("retroresume").executes(c -> {
                io.github.profetgit.countryroads.retro.Retrofit.paused = false;
                return 1;
            }))
            .then(Commands.literal("inhabitroads")
                .then(Commands.argument("radius", IntegerArgumentType.integer(16, 4000)).executes(c -> {
                    var level = c.getSource().getLevel();
                    var n = io.github.profetgit.countryroads.plan.RoadNetwork.get(level);
                    var at = net.minecraft.core.BlockPos.containing(c.getSource().getPosition());
                    int r = IntegerArgumentType.getInteger(c, "radius") >> 4, marked = 0;
                    for (int cx = (at.getX() >> 4) - r; cx <= (at.getX() >> 4) + r && marked < 3; cx += 5)
                        for (int cz = (at.getZ() >> 4) - r; cz <= (at.getZ() >> 4) + r && marked < 3; cz++)
                            if (n.mask(cx, cz).any()) {
                                level.getChunk(cx, cz).setInhabitedTime(io.github.profetgit.countryroads.retro.Retrofit.LIVED_IN * 2);
                                CountryRoads.LOG.info("CR-INHABIT chunk " + cx + "," + cz);
                                marked++;
                                cz += 6;
                            }
                    return marked;
                })))
            .then(Commands.literal("retrostats").executes(c -> {
                queue(() -> {
                    if (io.github.profetgit.countryroads.retro.Retrofit.busy()) return false;
                    var R = io.github.profetgit.countryroads.retro.Retrofit.class;
                    CountryRoads.LOG.info("CR-RETRO queued=" + io.github.profetgit.countryroads.retro.Retrofit.queued + " noRoad=" + io.github.profetgit.countryroads.retro.Retrofit.plain
                        + " painted=" + io.github.profetgit.countryroads.retro.Retrofit.painted + " livedIn=" + io.github.profetgit.countryroads.retro.Retrofit.skippedLivedIn
                        + " streetColumns=" + io.github.profetgit.countryroads.retro.Retrofit.streetsPainted + " leavesCleared=" + io.github.profetgit.countryroads.retro.Retrofit.leavesCleared
                        + " deferred=" + io.github.profetgit.countryroads.plan.RoadGate.deferredRoads + " capReleases=" + io.github.profetgit.countryroads.plan.RoadGate.releases + " campsSkipped=" + io.github.profetgit.countryroads.plan.RoadGate.skippedCamps + " campSteps=" + io.github.profetgit.countryroads.plan.RoadGate.campSteps + " campHeldMs=" + io.github.profetgit.countryroads.plan.RoadGate.campHeldNanos.get() / 1_000_000 + " campWaitsCut=" + io.github.profetgit.countryroads.plan.RoadGate.campWaitsCut +" crafted=" + io.github.profetgit.countryroads.retro.Retrofit.skippedCrafted + " deferredRescued=" + io.github.profetgit.countryroads.retro.Retrofit.deferredRescued + " logsCleared=" + io.github.profetgit.countryroads.retro.Retrofit.logsCleared + " restored=" + io.github.profetgit.countryroads.world.RoadColumns.restored + " savedByEvent=" + io.github.profetgit.countryroads.world.ChunkDataHooks.savedByEvent + " loadedByEvent=" + io.github.profetgit.countryroads.world.ChunkDataHooks.loadedByEvent + " craftedBlocks=" + io.github.profetgit.countryroads.retro.Retrofit.craftedSeen);
                    return true;
                });
                return 1;
            }))
            .then(Commands.literal("stats").executes(c -> {
                long n = io.github.profetgit.countryroads.world.TerrainSampler.columns.sum();
                CountryRoads.LOG.info("CR-STATS gatedChunks=" + io.github.profetgit.countryroads.plan.RoadGate.gatedFeatures
                    + " deferred=" + io.github.profetgit.countryroads.plan.RoadGate.deferredRoads + " waitingDeferred=" + io.github.profetgit.countryroads.plan.RoadGate.deferredChunks().length
                    + " waitingFinished=" + java.util.Arrays.stream(io.github.profetgit.countryroads.plan.RoadGate.deferredChunks()).filter(io.github.profetgit.countryroads.plan.RoadGate::finished).count()
                    + " painted=" + io.github.profetgit.countryroads.retro.Retrofit.painted + " keptOff=" + io.github.profetgit.countryroads.retro.Retrofit.skippedCrafted
                    + " blockedWaits=" + io.github.profetgit.countryroads.plan.RoadNetwork.blockedWaits.sum()
                    + " blockedMs=" + io.github.profetgit.countryroads.plan.RoadNetwork.blockedNanos.sum() / 1_000_000
                    + " denseMisses=" + TerrainSampler.DENSE_MISSES.sum() + " sparseMisses=" + TerrainSampler.SPARSE_MISSES.sum() + " batchFills=" + TerrainSampler.BATCH_FILLS.sum()
                    + " chunksByDenseMisses=" + missHist() + " routes=" + io.github.profetgit.countryroads.route.Router.ROUTES.sum() + " routeCells=" + io.github.profetgit.countryroads.route.Router.ROUTE_CELLS.sum()
                    + " ellipseCells=" + io.github.profetgit.countryroads.route.Router.ELLIPSE_CELLS.sum() + " prefetched=" + TerrainSampler.PREFETCHED.sum()
                    + " columns=" + n + " usPerColumn=" + (n == 0 ? 0 : io.github.profetgit.countryroads.world.TerrainSampler.columnNanos.sum() / 1000 / n));
                return 1;
            }))
            .then(Commands.literal("idle").executes(c -> {
                if (busy() || io.github.profetgit.countryroads.retro.Retrofit.busy()) return 0;
                CountryRoads.LOG.info("CR-IDLE");
                return 1;
            }))
            .then(Commands.literal("utfcompare")
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 5000)).executes(DevCommands::utfCompare)))
            .then(Commands.literal("sample")
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 100000)).executes(DevCommands::sample)
                    .then(Commands.literal("line").executes(DevCommands::sampleLine))))
            .then(Commands.literal("samplebench")
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 100000)).executes(DevCommands::sampleBench)))
            .then(Commands.literal("fillbench")
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 2000)).executes(c -> fillBench(c, 16))
                    .then(Commands.argument("singles", IntegerArgumentType.integer(1, 256)).executes(c -> fillBench(c, IntegerArgumentType.getInteger(c, "singles"))))))
            .then(Commands.literal("samplecheck")
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 100000)).executes(DevCommands::sampleCheck))));
    }

    private static String missHist() {
        var h = TerrainSampler.MISS_HIST;
        StringBuilder sb = new StringBuilder();
        int[] edges = {1, 2, 4, 8, 12, 16, 32, 39};
        int lo = 1;
        for (int e : edges) {
            long sum = 0;
            for (int i = lo; i <= Math.min(e, h.length() - 1); i++) sum += h.get(i);
            sb.append(lo == e ? "" + lo : lo + "-" + e).append(':').append(sum).append(' ');
            lo = e + 1;
        }
        return sb.toString().trim().replace(' ', ',');
    }

    private static int villages(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        BlockPos at = BlockPos.containing(c.getSource().getPosition());
        int r = IntegerArgumentType.getInteger(c, "radius") >> 4;
        long t0 = System.nanoTime();
        VillageOracle oracle = new VillageOracle(level, Set.of());
        List<VillageOracle.Village> found = oracle.find((at.getX() >> 4) - r, (at.getZ() >> 4) - r, (at.getX() >> 4) + r, (at.getZ() >> 4) + r);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        for (var v : found) c.getSource().sendSuccess(() -> Component.literal(v.structure() + " at " + v.pos().toShortString()), false);
        String line = "CR-VILLAGES sets=" + oracle.setNames() + " found=" + found.size() + " ms=" + ms;
        CountryRoads.LOG.info(line);
        c.getSource().sendSuccess(() -> Component.literal(line), false);
        return found.size();
    }

    /**
     * Removes the walking surface of loaded road columns the ways a player does not: level.setBlock to air (commands,
     * explosions), chunk.setBlockState to air (WorldEdit), and as controls stone in its place and the block over a column
     * raised by one. CR-ROADGONE counts how many of each still count as road (removed: 0 expected; controls: all).
     */
    private static int roadGone(CommandSourceStack src, int radius) {
        // queued behind a pregen still running
        TASKS.add(() -> {
            roadGoneNow(src, radius);
            return true;
        });
        return 1;
    }

    private static void roadGoneNow(CommandSourceStack src, int radius) {
        ServerLevel level = src.getLevel();
        BlockPos at = BlockPos.containing(src.getPosition());
        java.util.List<BlockPos> cols = new java.util.ArrayList<>();
        for (int x = at.getX() - radius; x <= at.getX() + radius; x += 3)
            for (int z = at.getZ() - radius; z <= at.getZ() + radius; z += 3) {
                level.getChunk(x >> 4, z >> 4);
                if (!io.github.profetgit.countryroads.world.RoadColumns.isRoad(level, x, z)) continue;
                int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                BlockPos p = new BlockPos(x, y, z);
                if (level.getBlockState(p).getCollisionShape(level, p).isEmpty()) continue;
                cols.add(p);
            }
        int[] still = new int[4], tried = new int[4];
        for (int i = 0; i < cols.size(); i++) {
            BlockPos p = cols.get(i);
            int mode = i % 4;
            var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
            switch (mode) {
                case 0 -> level.setBlock(p, air, 3);
                case 1 -> level.getChunkAt(p).setBlockState(p, air, /*? if >=1.21.11 {*/0/*?} else {*//*false*//*?}*/);
                case 2 -> level.setBlock(p, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                default -> {
                    level.setBlock(p.above(), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), 3);
                    level.setBlock(p.above(), air, 3);
                }
            }
            tried[mode]++;
            if (io.github.profetgit.countryroads.world.RoadColumns.isRoad(level, p.getX(), p.getZ())) still[mode]++;
        }
        boolean ok = cols.size() >= 8 && still[0] == 0 && still[1] == 0 && still[2] == tried[2];
        String line = "CR-ROADGONE " + (ok ? "PASS" : "FAIL") + " setBlockAir=" + still[0] + "/" + tried[0] + " chunkAir=" + still[1] + "/" + tried[1]
            + " stone(control)=" + still[2] + "/" + tried[2] + " aboveAddedRemoved=" + still[3] + "/" + tried[3];
        CountryRoads.LOG.info(line);
    }

    /** Destinations (#countryroads:destinations) around here, each with its branch road once planned: CR-DEST, CR-DESTSHOT cameras, CR-DESTS. */
    private static int destinations(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        BlockPos at = BlockPos.containing(c.getSource().getPosition());
        int r = IntegerArgumentType.getInteger(c, "radius") >> 4;
        var net = io.github.profetgit.countryroads.plan.RoadNetwork.get(level);
        if (net == null || net.destinations == null) {
            CountryRoads.LOG.info("CR-DESTS none (revision " + io.github.profetgit.countryroads.Config.world().revision + ", no network or empty tag)");
            return 0;
        }
        var found = net.destinations.find((at.getX() >> 4) - r, (at.getZ() >> 4) - r, (at.getX() >> 4) + r, (at.getZ() >> 4) + r);
        List<VillageOracle.Village> ds = new java.util.ArrayList<>();
        List<java.util.concurrent.CompletableFuture<io.github.profetgit.countryroads.plan.EdgePlan>> fs = new java.util.ArrayList<>();
        int noVillage = 0;
        for (var d : found) {
            var e = net.destinationEdge(d);
            if (e == null) {
                noVillage++;
                CountryRoads.LOG.info("CR-DEST " + d.structure() + " at " + d.pos().toShortString() + " no village within " + io.github.profetgit.countryroads.plan.RoadNetwork.DEST_MAX);
                continue;
            }
            ds.add(d);
            fs.add(net.plan(e));
        }
        int nv = noVillage;
        TASKS.add(() -> {
            for (var f : fs) if (!f.isDone()) return false;
            int routed = 0;
            for (int i = 0; i < ds.size(); i++) {
                var d = ds.get(i);
                var p = fs.get(i).getNow(null);
                var e = net.destinationEdge(d);
                var v = e.a().equals(d) ? e.b() : e.a();
                if (p == null) {
                    CountryRoads.LOG.info("CR-DEST " + d.structure() + " at " + d.pos().toShortString() + " village " + v.pos().toShortString() + " no road");
                    continue;
                }
                routed++;
                int end = e.a().equals(d) ? 0 : p.length() - 1, in = e.a().equals(d) ? Math.min(p.length() - 1, 30) : Math.max(0, p.length() - 31);
                double ex = p.x[end], ez = p.z[end], ix = p.x[in], iz = p.z[in];
                double dx = d.pos().getX() - ix, dz = d.pos().getZ() - iz;
                float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                CountryRoads.LOG.info("CR-DEST " + d.structure() + " at " + d.pos().toShortString() + " village " + v.pos().toShortString()
                    + " len=" + p.length() + " end=" + Math.round(ex) + "," + Math.round(ez) + " y=" + Math.round(p.y[end]) + " signs=" + p.decor.stream().filter(x -> x.type() == io.github.profetgit.countryroads.plan.EdgePlan.SIGN).count());
                CountryRoads.LOG.info("CR-DESTSHOT " + Math.round(ix) + " " + Math.round(p.y[in] + 14) + " " + Math.round(iz) + " " + Math.round(yaw) + " 25 dest" + i);
            }
            CountryRoads.LOG.info("CR-DESTS found=" + found.size() + " routed=" + routed + " noVillage=" + nv + " sets=" + net.destinations.setNames());
            return true;
        });
        return found.size();
    }

    private static int oracleCheck(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        BlockPos at = BlockPos.containing(c.getSource().getPosition());
        int r = IntegerArgumentType.getInteger(c, "radius") >> 4;
        int minX = (at.getX() >> 4) - r, minZ = (at.getZ() >> 4) - r, maxX = (at.getX() >> 4) + r, maxZ = (at.getZ() >> 4) + r;
        long t0 = System.nanoTime();
        VillageOracle oracle = new VillageOracle(level, Set.of());
        Set<String> predicted = new TreeSet<>();
        for (var v : oracle.find(minX, minZ, maxX, maxZ)) predicted.add(v.structure() + "@" + v.chunk().x() + "," + v.chunk().z());
        long predictMs = (System.nanoTime() - t0) / 1_000_000;

        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Set<String> actual = new TreeSet<>();
        long t1 = System.nanoTime();
        int side = 2 * r + 1;
        int total = side * side;
        int[] next = {0};
        CommandSourceStack src = c.getSource();
        TASKS.add(() -> {
            long until = System.nanoTime() + 40_000_000L;
            while (next[0] < total && System.nanoTime() < until) {
                int cx = minX + next[0] % side, cz = minZ + next[0] / side;
                next[0]++;
                ChunkAccess chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.STRUCTURE_STARTS, true);
                if (chunk == null) continue;
                for (Map.Entry<Structure, StructureStart> e : chunk.getAllStarts().entrySet()) {
                    if (!e.getValue().isValid()) continue;
                    Holder<Structure> h = registry.wrapAsHolder(e.getKey());
                    if (!VillageOracle.isVillage(h, Set.of(), oracle.revision())) continue;
                    var box = e.getValue().getBoundingBox();
                    if (oracle.revision() >= 3 && VillageOracle.aloft(level, level.getChunkSource().getGenerator(), level.getChunkSource().randomState(),
                        new BlockPos(box.minX() + box.getXSpan() / 2, box.minY(), box.minZ() + box.getZSpan() / 2))) continue;
                    actual.add(registry.getKey(e.getKey()) + "@" + cx + "," + cz);
                }
            }
            if (next[0] < total) return false;
            long genMs = (System.nanoTime() - t1) / 1_000_000;
            Set<String> missing = new HashSet<>(actual);
            missing.removeAll(predicted);
            Set<String> extra = new HashSet<>(predicted);
            extra.removeAll(actual);
            String verdict = missing.isEmpty() && extra.isEmpty() ? "PASS" : "FAIL";
            String line = "CR-ORACLE " + verdict + " chunks=" + total + " predicted=" + predicted.size() + " actual=" + actual.size()
                + " missing=" + missing + " extra=" + extra + " predictMs=" + predictMs + " genMs=" + genMs
                + " dry=" + io.github.profetgit.countryroads.world.StartDry.calls.sum() + "/cancelled=" + io.github.profetgit.countryroads.world.StartDry.cancelled.sum()
                + "/failed=" + io.github.profetgit.countryroads.world.StartDry.failed.sum() + "/us=" + io.github.profetgit.countryroads.world.StartDry.nanos.sum() / 1000 / Math.max(1, io.github.profetgit.countryroads.world.StartDry.calls.sum())
                + " oldReads=" + io.github.profetgit.countryroads.world.OldChunks.reads.sum() + " oldDropped=" + io.github.profetgit.countryroads.world.OldChunks.dropped.sum();
            CountryRoads.LOG.info(line);
            src.sendSuccess(() -> Component.literal(line), false);
            return true;
        });
        return 1;
    }

    private static int utfCompare(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        int n = IntegerArgumentType.getInteger(c, "count");
        TerrainSampler sampler = new TerrainSampler(level);
        RandomSource rnd = RandomSource.create(7);
        long fastNs = 0, slowNs = 0;
        int within1 = 0, within3 = 0, worst = 0, wetAgree = 0, waterAgree = 0;
        long sumDiff = 0;
        int shown = 0;
        for (int i = 0; i < n; i++) {
            int x = rnd.nextInt(8000) - 4000, z = rnd.nextInt(8000) - 4000;
            long t0 = System.nanoTime();
            var f = sampler.sample(x, z);
            long t1 = System.nanoTime();
            var s = sampler.sampleColumn(x, z);
            long t2 = System.nanoTime();
            fastNs += t1 - t0;
            slowNs += t2 - t1;
            int d = Math.abs(f.ground() - s.ground());
            sumDiff += d;
            worst = Math.max(worst, d);
            if (d <= 1) within1++;
            if (d <= 3) within3++;
            if ((d > 1 || f.wet() != s.wet() || f.water() != s.water()) && shown++ < 25) CountryRoads.LOG.info("CR-UTFDIFF " + x + "," + z + " fast=" + f + " slow=" + s);
            if (f.wet() == s.wet()) wetAgree++;
            if (f.water() == s.water()) waterAgree++;
        }
        String line = String.format("CR-UTFCOMPARE n=%d fastUs=%.1f slowUs=%.1f groundDiffMean=%.2f max=%d within1=%d within3=%d wetAgree=%d waterEqual=%d",
            n, fastNs / 1000.0 / n, slowNs / 1000.0 / n, sumDiff / (double) n, worst, within1, within3, wetAgree, waterAgree);
        CountryRoads.LOG.info(line);
        c.getSource().sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** `sample <n> line`: n consecutive columns east of the position, the way a road plan samples (CR-SAMPLELINE). */
    private static int sampleLine(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        int n = IntegerArgumentType.getInteger(c, "count");
        BlockPos at = BlockPos.containing(c.getSource().getPosition());
        TerrainSampler sampler = new TerrainSampler(level);
        long sum = 0, t0 = System.nanoTime();
        for (int i = 0; i < n; i++) sum += sampler.sample(at.getX() + i, at.getZ()).ground();
        double us = (System.nanoTime() - t0) / 1000.0 / n;
        String line = String.format("CR-SAMPLELINE n=%d usPerColumn=%.1f meanY=%.1f", n, us, sum / (double) n);
        CountryRoads.LOG.info(line);
        c.getSource().sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** `samplebench <n>`: n far-apart single columns each way, interleaved in one JVM: vanilla getBaseColumn, our slow wrap, our fast wrap (CR-SAMPLEBENCH). */
    private static int sampleBench(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        int n = IntegerArgumentType.getInteger(c, "count");
        BlockPos at = BlockPos.containing(c.getSource().getPosition());
        RandomSource rnd = RandomSource.create(17);
        long[] ns = new long[4];
        int mismatches = 0;
        boolean was = io.github.profetgit.countryroads.world.BatchColumns.FAST_WRAP, engine = TerrainSampler.ENGINE;
        TerrainSampler sampler = new TerrainSampler(level);
        try {
            for (int i = 0; i < n; i++) {
                for (int m = 0; m < 4; m++) {
                    int x = at.getX() + (rnd.nextInt(2001) - 1000) * 16 + 8, z = at.getZ() + (rnd.nextInt(2001) - 1000) * 16 + 8;
                    // the engine as the router uses it: neighbouring cells one after the other
                    if (m == 3) {
                        x = (at.getX() >> 4 << 4) + 8 + (i % 40) * 16;
                        z = (at.getZ() >> 4 << 4) + 8 + (i / 40) * 16;
                    }
                    long t0 = System.nanoTime();
                    TerrainSampler.Sample s;
                    if (m == 0) s = sampler.sampleColumn(x, z);
                    else {
                        TerrainSampler.ENGINE = m == 3;
                        io.github.profetgit.countryroads.world.BatchColumns.FAST_WRAP = m >= 2;
                        s = sampler.sampleSparse(x, z);
                    }
                    ns[m] += System.nanoTime() - t0;
                    if (m > 0 && !s.equals(sampler.sampleColumn(x, z))) mismatches++;
                }
            }
        } finally {
            io.github.profetgit.countryroads.world.BatchColumns.FAST_WRAP = was;
            TerrainSampler.ENGINE = engine;
        }
        String line = String.format("CR-SAMPLEBENCH n=%d usVanilla=%.0f usSlowWrap=%.0f usFastWrap=%.0f usEngine=%.0f mismatches=%d", n, ns[0] / 1e3 / n, ns[1] / 1e3 / n, ns[2] / 1e3 / n, ns[3] / 1e3 / n, mismatches);
        CountryRoads.LOG.info(line);
        c.getSource().sendSuccess(() -> Component.literal(line), false);
        return mismatches;
    }

    /** `fillbench <chunks> [singles]`: whole-chunk batch against single columns in far-apart chunks (CR-FILLBENCH; the first 3 chunks warm up). */
    private static int fillBench(CommandContext<CommandSourceStack> c, int singles) {
        ServerLevel level = c.getSource().getLevel();
        int n = IntegerArgumentType.getInteger(c, "count");
        BlockPos at = BlockPos.containing(c.getSource().getPosition());
        RandomSource rnd = RandomSource.create(23);
        TerrainSampler sampler = new TerrainSampler(level);
        long fill = 0, single = 0, bad = 0;
        int counted = 0;
        for (int i = 0; i < n + 3; i++) {
            int cx = (at.getX() >> 4) + rnd.nextInt(4001) - 2000, cz = (at.getZ() >> 4) + rnd.nextInt(4001) - 2000;
            long[] r = sampler.benchChunk(cx, cz, singles);
            if (r[0] < 0) {
                c.getSource().sendFailure(Component.literal("CR-FILLBENCH batch unsupported"));
                return 0;
            }
            if (i < 3) continue;
            fill += r[0];
            single += r[1];
            bad += r[2];
            counted++;
        }
        double fillMs = fill / 1e6 / counted, singleMs = single / 1e6 / counted / singles;
        String line = String.format("CR-FILLBENCH chunks=%d singles=%d fillMs=%.2f singleMs=%.2f fillOverSingle=%.1f mismatches=%d", counted, singles, fillMs, singleMs, fillMs / singleMs, bad);
        CountryRoads.LOG.info(line);
        c.getSource().sendSuccess(() -> Component.literal(line), false);
        return (int) bad;
    }

    /** `samplecheck <n>`: n columns around the position, batch sampler against the single-column one (CR-SAMPLECHECK). */
    private static int sampleCheck(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        int n = IntegerArgumentType.getInteger(c, "count");
        BlockPos at = BlockPos.containing(c.getSource().getPosition());
        TerrainSampler sampler = new TerrainSampler(level);
        RandomSource rnd = RandomSource.create(11);
        int mismatches = 0;
        StringBuilder examples = new StringBuilder();
        for (int i = 0; i < n; i++) {
            int x = at.getX() + rnd.nextInt(129) - 64, z = at.getZ() + rnd.nextInt(129) - 64;
            var a = sampler.sample(x, z);
            var b = sampler.sampleColumn(x, z);
            if (!a.equals(b) && mismatches++ < 8) examples.append(String.format("[%d,%d batch=%s column=%s]", x, z, a, b));
        }
        for (int i = 0; i < n / 4; i++) {
            int x = at.getX() + (rnd.nextInt(129) - 64) * 16 + 8, z = at.getZ() + (rnd.nextInt(129) - 64) * 16 + 8;
            var a = sampler.sampleSparse(x, z);
            var b = sampler.sampleColumn(x, z);
            if (!a.equals(b) && mismatches++ < 8) examples.append(String.format("[%d,%d single=%s column=%s]", x, z, a, b));
        }
        String line = mismatches == 0 ? String.format("CR-SAMPLECHECK PASS n=%d", n)
            : String.format("CR-SAMPLECHECK FAIL mismatches=%d examples=[%s]", mismatches, examples);
        CountryRoads.LOG.info(line);
        c.getSource().sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    private static int sample(CommandContext<CommandSourceStack> c) {
        ServerLevel level = c.getSource().getLevel();
        int n = IntegerArgumentType.getInteger(c, "count");
        TerrainSampler sampler = new TerrainSampler(level);
        RandomSource rnd = RandomSource.create(42);
        long sum = 0;
        int wet = 0, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            var s = sampler.sample(rnd.nextInt(20000) - 10000, rnd.nextInt(20000) - 10000);
            sum += s.ground();
            if (s.wet()) wet++;
            minY = Math.min(minY, s.ground());
            maxY = Math.max(maxY, s.ground());
        }
        double us = (System.nanoTime() - t0) / 1000.0 / n;
        String line = String.format("CR-SAMPLE n=%d usPerColumn=%.1f meanY=%.1f minY=%d maxY=%d wet=%d", n, us, sum / (double) n, minY, maxY, wet);
        CountryRoads.LOG.info(line);
        c.getSource().sendSuccess(() -> Component.literal(line), false);
        return 1;
    }
}
