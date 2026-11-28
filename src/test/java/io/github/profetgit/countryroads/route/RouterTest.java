package io.github.profetgit.countryroads.route;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.github.profetgit.countryroads.plan.Planner;
import io.github.profetgit.countryroads.world.Overworld;
import org.junit.jupiter.api.Test;

/** A route on real seed-12345 terrain: found, and the same every time (the router's output is part of the road hash). */
class RouterTest {
    static long fingerprint(Router.Result r) {
        long h = 1469598103934665603L;
        for (int[] p : r.points()) for (int v : p) h = (h ^ v) * 1099511628211L;
        return h ^ r.cost();
    }

    @Test
    void routeIsFoundAndRepeatable() {
        Router.Result a = new Router(Overworld.sampler(12345)).route(-347, 1860, 100, 1972, Planner.ELLIPSE);
        Router.Result b = new Router(Overworld.sampler(12345)).route(-347, 1860, 100, 1972, Planner.ELLIPSE);
        assertNotNull(a, "no route");
        assertEquals(fingerprint(a), fingerprint(b));
        // 1.0.0-beta.8's router on seed 12345 (a change here moves roads in new worlds: gate it on Config.REVISION)
        assertEquals(0x898aa29cff53693eL, fingerprint(a), "route changed");
        System.out.println("CR-TEST route points=" + a.points().size() + " cost=" + a.cost() + " expansions=" + a.expansions() + " fingerprint=" + Long.toHexString(fingerprint(a)));
    }
}
