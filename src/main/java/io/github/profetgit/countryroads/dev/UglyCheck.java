package io.github.profetgit.countryroads.dev;

import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.plan.Edge;
import io.github.profetgit.countryroads.plan.EdgePlan;
import io.github.profetgit.countryroads.plan.RoadNetwork;
import io.github.profetgit.countryroads.world.TerrainSampler;
import io.github.profetgit.countryroads.world.VillageOracle;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * Ugly-road finder: judges planned roads (no chunks generated) and prints one CR-UGLY line per fault:
 * CR-UGLY kind x z size A->B. Sizes are blocks, except hairpin/loop (blocks walked) and corner (degrees).
 */
public final class UglyCheck {
    private UglyCheck() {}

    private record Bridge(EdgePlan p, int a, int b) {}

    /** The faults one road has on its own, as {x, z}: the planner routes such a road again. trunks: the roads it shares with. */
    public static List<int[]> faults(TerrainSampler terrain, VillageOracle oracle, EdgePlan p, List<EdgePlan> trunks) {
        List<String> out = new ArrayList<>();
        List<Bridge> bridges = new ArrayList<>();
        judge(terrain, oracle, p, trunks, bridges, out);
        // the neighbouring roads' bridges too: a new one must not cross or double them
        for (EdgePlan t : trunks) judge(terrain, oracle, t, trunks, bridges, new ArrayList<>());
        crossings(bridges, out);
        String mine = p.edge.a().pos().toShortString().replace(" ", "") + "->" + p.edge.b().pos().toShortString().replace(" ", "");
        return out.stream().map(s -> s.split(" ")).filter(a -> a[5].equals(mine))
            .map(a -> new int[]{Integer.parseInt(a[2]), Integer.parseInt(a[3])}).toList();
    }

    private static void report(CommandSourceStack src, String line) {
        src.sendSuccess(() -> Component.literal(line), false);
        CountryRoads.LOG.info(line);
    }

    static int run(CommandSourceStack src, int radius) {
        RoadNetwork n = RoadNetwork.get(src.getLevel());
        if (n == null) return 0;
        BlockPos at = BlockPos.containing(src.getPosition());
        Set<Edge> edges = new LinkedHashSet<>();
        for (int rx = (at.getX() - radius) >> 9; rx <= (at.getX() + radius) >> 9; rx++)
            for (int rz = (at.getZ() - radius) >> 9; rz <= (at.getZ() + radius) >> 9; rz++)
                edges.addAll(n.edgesInRegion(rx, rz));
        List<CompletableFuture<EdgePlan>> fs = edges.stream().map(n::plan).toList();
        DevCommands.queue(() -> {
            if (!fs.stream().allMatch(CompletableFuture::isDone)) return false;
            List<EdgePlan> plans = fs.stream().map(f -> f.getNow(null)).filter(p -> p != null).toList();
            List<String> out = new ArrayList<>();
            List<Bridge> bridges = new ArrayList<>();
            for (EdgePlan p : plans) {
                List<EdgePlan> near = new ArrayList<>(plans);
                for (Edge d : n.trunkDeps(p.edge)) {
                    EdgePlan t = n.plan(d).join();
                    if (t != null) near.add(t);
                }
                judge(n.terrain, n.oracle, p, near, bridges, out);
            }
            crossings(bridges, out);
            out.forEach(s -> report(src, s));
            if (Boolean.getBoolean("countryroads.uglyWhy")) why(plans, out).forEach(s -> report(src, s));
            report(src, "CR-UGLYSUM edges=" + edges.size() + " roads=" + plans.size() + " faults=" + out.size()
                + " length=" + plans.stream().mapToInt(EdgePlan::length).sum());
            return true;
        });
        return 1;
    }

    /** -Dcountryroads.uglyWhy: the samples around each height fault, kind, road/ground height, flags (p pinned, s shared, w wet, c connector). */
    private static List<String> why(List<EdgePlan> plans, List<String> faults) {
        List<String> out = new ArrayList<>();
        for (String f : faults) {
            String[] a = f.split(" ");
            if (!a[1].equals("trench") && !a[1].equals("wall") && !a[1].equals("step")) continue;
            for (EdgePlan p : plans) {
                if (!a[5].equals(p.edge.a().pos().toShortString().replace(" ", "") + "->" + p.edge.b().pos().toShortString().replace(" ", ""))) continue;
                for (int i = 0; i < p.length(); i++) {
                    if ((int) p.x[i] != Integer.parseInt(a[2]) || (int) p.z[i] != Integer.parseInt(a[3])) continue;
                    StringBuilder sb = new StringBuilder("CR-WHY " + a[1] + " " + a[2] + " " + a[3] + " " + a[4] + " n=" + p.length() + " i=" + i);
                    for (int k = Math.max(0, i - 40); k < Math.min(p.length(), i + 41); k++)
                        sb.append(' ').append(k).append(':').append("GCBWT".charAt(p.kind[k])).append(':').append(Math.round(p.y[k] * 10) / 10f).append(':').append(Math.round(p.ground[k]))
                            .append(':').append(p.pinned[k] ? "p" : "").append(p.shared[k] ? "s" : "").append(p.wet[k] ? "w" : "").append(k < p.connA || k >= p.length() - p.connB ? "c" : "");
                    out.add(sb.toString());
                    break;
                }
                break;
            }
        }
        return out;
    }

    private static void fault(List<String> out, String kind, EdgePlan p, int i, long size) {
        out.add("CR-UGLY " + kind + " " + (int) p.x[i] + " " + (int) p.z[i] + " " + size + " "
            + p.edge.a().pos().toShortString().replace(" ", "") + "->" + p.edge.b().pos().toShortString().replace(" ", "") + " " + where(p, i));
    }

    /** V near a village connector, S near a shared stretch, B near a bridge, - open road. */
    private static String where(EdgePlan p, int i) {
        String s = i < p.connA + 12 || i >= p.length() - p.connB - 12 ? "V" : "";
        boolean shared = false, bridge = false;
        for (int k = Math.max(0, i - 20); k <= Math.min(p.length() - 1, i + 20); k++) {
            shared |= p.shared != null && p.shared[k];
            bridge |= p.kind[k] == EdgePlan.BRIDGE;
        }
        s += (shared ? "S" : "") + (bridge ? "B" : "");
        return s.isEmpty() ? "-" : s;
    }

    private static void judge(TerrainSampler terrain, VillageOracle oracle, EdgePlan p, List<EdgePlan> trunks, List<Bridge> bridges, List<String> out) {
        int len = p.length();
        TerrainSampler.Sample[] here = new TerrainSampler.Sample[len];
        for (int i = 0; i < len; i++) here[i] = terrain.sample((int) Math.floor(p.x[i]), (int) Math.floor(p.z[i]));
        boolean[] own = new boolean[len];
        for (int i = 0; i < len; i++) own[i] = p.shared == null || !p.shared[i];

        // wall (road built high over the land it crosses) and trench (road sunk deep into it). A natural cliff beside
        // a road is not the road's doing: only the road's own width counts.
        float[] wall = new float[len], trench = new float[len];
        for (int i = 2; i < len - 2; i++) {
            if (!own[i] || p.kind[i] != EdgePlan.GROUND || p.open != null && p.open[i]) continue;
            wall[i] = p.y[i] - Math.max(here[i].ground(), here[i].water());
            int[] five = new int[5];
            for (int k = 0; k < 5; k++) five[k] = here[i + k - 2].ground();
            java.util.Arrays.sort(five);
            trench[i] = five[2] - p.y[i];
        }
        runs(p, out, "wall", wall, 6, 3);
        runs(p, out, "trench", trench, 6, 3);

        for (int i = 0; i < len; i++) {
            if (p.kind[i] != EdgePlan.BRIDGE) continue;
            int j = i;
            while (j + 1 < len && p.kind[j + 1] == EdgePlan.BRIDGE) j++;
            float top = 0;
            int high = 0, dry = 0, topAt = i;
            for (int k = i; k <= j; k++) {
                float h = p.y[k] - Math.max(here[k].ground(), here[k].water());
                if (h > top) {
                    top = h;
                    topAt = k;
                }
                if (h >= 9) high++;
                if (!here[k].wet() && h >= 3) dry++;
            }
            if (own[(i + j) / 2]) {
                if (high >= 24) fault(out, "skybridge", p, topAt, Math.round(top));
                if (dry >= 40) fault(out, "drybridge", p, (i + j) / 2, dry);
                if (j - i >= 4) bridges.add(new Bridge(p, i, j));
            }
            i = j;
        }

        float worst = 0;
        int worstAt = -1;
        for (int i = 0; i + 1 < len; i++) {
            float step = Math.abs(p.y[i + 1] - p.y[i]);
            if (own[i] && p.kind[i] != EdgePlan.TUNNEL && step > 1.2f && step > worst) {
                worst = step;
                worstAt = i;
            }
        }
        if (worstAt >= 0) fault(out, "step", p, worstAt, Math.round(worst));

        for (int i = 0; i < len; i++) {
            if (p.kind[i] != EdgePlan.BOARDWALK || !own[i]) continue;
            float h = p.y[i] - Math.max(here[i].ground(), here[i].water());
            if (h > 2.5f) {
                fault(out, "floatwalk", p, i, Math.round(h));
                break;
            }
        }

        // a shared stretch is painted by the earlier road: where that road is not there, this one is cut off
        for (int i = 0; i < len; i++) {
            if (own[i]) continue;
            double best = Double.MAX_VALUE;
            for (EdgePlan t : trunks) {
                if (t == p) continue;
                for (int k = 0; k < t.length() && best > 2.5; k++) {
                    if (t.shared != null && t.shared[k]) continue;
                    double d = Math.hypot(t.x[k] - p.x[i], t.z[k] - p.z[i]);
                    if (d < best && Math.abs(t.y[k] - p.y[i]) <= 1.5) best = d;
                }
                if (best <= 2.5) break;
            }
            if (best > 2.5) {
                fault(out, "gap", p, i, Math.round(Math.min(99, best)));
                break;
            }
        }

        for (int i = 4; i < len - 4; i++) {
            double h1 = Math.atan2(p.z[i] - p.z[i - 4], p.x[i] - p.x[i - 4]), h2 = Math.atan2(p.z[i + 4] - p.z[i], p.x[i + 4] - p.x[i]);
            double turn = Math.abs(Math.toDegrees(Math.atan2(Math.sin(h2 - h1), Math.cos(h2 - h1))));
            if (own[i] && turn > 100 && i > p.connA - 4 && i < len - p.connB + 4) {
                fault(out, "corner", p, i, Math.round(turn));
                i += 16;
            }
        }

        // hairpin: a long way walked to come back nearly to the same place
        for (int i = 0; i < len - 40; i += 2) {
            int back = -1;
            for (int j = i + 40; j < Math.min(len, i + 200); j += 2)
                if (Math.hypot(p.x[j] - p.x[i], p.z[j] - p.z[i]) < 16 && j - i > 3 * Math.hypot(p.x[j] - p.x[i], p.z[j] - p.z[i]) + 16) back = j;
            if (back < 0 || !own[(i + back) / 2]) continue;
            fault(out, "hairpin", p, (i + back) / 2, back - i);
            i = back;
        }

        villageLoop(oracle, p, p.edge.a(), false, own, out);
        villageLoop(oracle, p, p.edge.b(), true, own, out);

        // ruler-straight
        for (int i = 0; i < len; ) {
            int j = i + 1;
            while (j < len && p.kind[j] == EdgePlan.GROUND && p.kind[i] == EdgePlan.GROUND && !(p.open != null && p.open[j]) && straight(p, i, j)) j++;
            if (j - i > 96 && own[(i + j - 1) / 2]) {
                fault(out, "straight", p, (i + j - 1) / 2, j - i);
                i = j;
            } else i += 8;
        }
    }

    private static boolean straight(EdgePlan p, int a, int b) {
        double cx = p.x[b] - p.x[a], cz = p.z[b] - p.z[a], l = Math.hypot(cx, cz);
        if (l < 1) return true;
        for (int k = a + 4; k < b; k += 4)
            if (Math.abs((p.x[k] - p.x[a]) * cz - (p.z[k] - p.z[a]) * cx) / l > 1.5) return false;
        return true;
    }

    /** One fault per stretch of at least min samples at or over the limit, at its worst sample. */
    private static void runs(EdgePlan p, List<String> out, String kind, float[] v, float limit, int min) {
        for (int i = 0; i < v.length; i++) {
            if (v[i] < limit) continue;
            int j = i, top = i, count = 0, miss = 0;
            for (int k = i; k < v.length && miss <= 8; k++) {
                if (v[k] >= limit) {
                    j = k;
                    count++;
                    miss = 0;
                    if (v[k] > v[top]) top = k;
                } else miss++;
            }
            if (count >= min) fault(out, kind, p, top, Math.round(v[top]));
            i = j;
        }
    }

    /** The road leaves the village, then comes back past its streets. */
    private static void villageLoop(VillageOracle oracle, EdgePlan p, VillageOracle.Village v, boolean atEnd, boolean[] own, List<String> out) {
        if (v.destination()) return;
        var bands = oracle.footprint(v).bands();
        if (bands.isEmpty()) return;
        List<int[]> streets = bands.columns();
        int len = p.length();
        boolean far = false;
        for (int s = 0; s < Math.min(len, 320); s += 4) {
            int i = atEnd ? len - 1 - s : s;
            double near = Double.MAX_VALUE;
            for (int[] c : streets) near = Math.min(near, Math.hypot(c[0] + 0.5 - p.x[i], c[1] + 0.5 - p.z[i]));
            if (near > 48) far = true;
            else if (near <= 16 && (far || s > 2 * near + 56) && own[i]) {
                fault(out, "villageloop", p, i, s);
                return;
            }
        }
    }

    /** Two bridges close by at an angle, or side by side. */
    private static void crossings(List<Bridge> bridges, List<String> out) {
        for (int i = 0; i < bridges.size(); i++) {
            Bridge a = bridges.get(i);
            for (int j = i + 1; j < bridges.size(); j++) {
                Bridge b = bridges.get(j);
                if (a.p == b.p && b.a - a.b > 64) continue;
                double best = Double.MAX_VALUE;
                int at = a.a;
                for (int k = a.a; k <= a.b; k++)
                    for (int m = b.a; m <= b.b; m++) {
                        double d = Math.hypot(a.p.x[k] - b.p.x[m], a.p.z[k] - b.p.z[m]);
                        if (d < best) {
                            best = d;
                            at = k;
                        }
                    }
                if (best > 24) continue;
                double h1 = Math.atan2(a.p.z[a.b] - a.p.z[a.a], a.p.x[a.b] - a.p.x[a.a]), h2 = Math.atan2(b.p.z[b.b] - b.p.z[b.a], b.p.x[b.b] - b.p.x[b.a]);
                double angle = Math.abs(Math.toDegrees(Math.atan2(Math.sin(h2 - h1), Math.cos(h2 - h1))));
                if (angle > 90) angle = 180 - angle;
                if (angle > 45) fault(out, "crossbridge", a.p, at, Math.round(angle));
                else if (a.p != b.p && best > 3) fault(out, "twinbridge", a.p, at, Math.round(best));
            }
        }
    }
}
