package io.github.profetgit.countryroads.plan;

import io.github.profetgit.countryroads.Config;

import java.util.concurrent.ThreadFactory;

/** Sizes and thread settings of the background pools. Inside a game client the integrated server shares the CPU with the renderer, so the pools stay small there. */
public final class Workers {
    /** Set by the loader's client entry; false on a dedicated server. */
    public static volatile boolean inClient;

    private static final int CORES = Runtime.getRuntime().availableProcessors();

    private Workers() {}

    private static boolean budget() {
        return inClient || Boolean.getBoolean("countryroads.clientBudget");
    }

    private static int configured() {
        return Math.max(0, Config.get().backgroundThreads);
    }

    public static int planners() {
        Integer flag = Integer.getInteger("countryroads.planThreads");
        if (flag != null) return flag;
        int n = configured();
        if (n > 0) return Math.max(2, n);
        return budget() ? Math.clamp(CORES / 4, 2, 4) : Math.max(2, CORES / 2);
    }

    public static int samplers() {
        Integer flag = Integer.getInteger("countryroads.sampleThreads");
        if (flag != null) return flag;
        int n = configured();
        if (n > 0) return n;
        return budget() ? Math.clamp(CORES / 4, 1, 4) : Math.max(1, CORES / 2);
    }

    public static int scanners() {
        Integer flag = Integer.getInteger("countryroads.scanThreads");
        if (flag != null) return flag;
        int n = configured();
        if (n > 0) return Math.min(n, 3);
        return budget() ? Math.clamp(CORES / 4, 1, 3) : Math.max(1, CORES / 2);
    }

    /** Daemon threads at the lowest priority: the game's own threads come first. */
    public static ThreadFactory factory(java.util.function.Supplier<String> name) {
        return r -> {
            Thread t = new Thread(r, name.get());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        };
    }

    public static ThreadFactory factory(String name) {
        return factory(() -> name);
    }
}
