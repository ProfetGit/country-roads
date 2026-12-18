package io.github.profetgit.countryroads.client;

import net.minecraft.client.Minecraft;
import io.github.profetgit.countryroads.CountryRoads;
import io.github.profetgit.countryroads.path.PathNotice;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Client side, loader-neutral: the stake path card beside the crosshair (the platform client entry wires these). */
public final class CountryRoadsClient {
    /** Dev: log each notice received and the first HUD layer call after it ({@code -Dcountryroads.traceNotices=true}). */
    private static final boolean TRACE = Boolean.getBoolean("countryroads.traceNotices");
    private static volatile boolean traceDraw;

    private CountryRoadsClient() {}

    /** Client init, called by each loader's client entry: the shared Profet settings screen (26.3). */
    public static void init() {
        //? if >=26.3
        CountrySettings.register();
    }

    /** The settings screen the loaders' config buttons open. */
    public static net.minecraft.client.gui.screens.Screen configScreen(net.minecraft.client.gui.screens.Screen parent) {
        //? if >=26.3 {
        return io.github.profetgit.profetsettings.ProfetSettings.screen(parent, CountryRoads.ID);
        //?} else {
        /*return new ConfigScreen(parent);
        *///?}
    }

    /** A notice from the server, on the client thread. */
    public static void receive(PathNotice notice) {
        if (TRACE) {
            CountryRoads.LOG.info("CR-NOTICE-RECV code={} a={} thread={}", notice.code(), notice.a(), Thread.currentThread().getName());
            traceDraw = true;
        }
        PathHud.receive(notice);
    }

    //? if >=26.4 {
    /*// The HUD layer shape from 26.4 on: the frame's timing is asked for.
    public static void drawHud(GuiGraphicsExtractor g) {
        drawHud(g, Minecraft.getInstance().getDeltaTracker());
    }
    *///?}

    public static void drawHud(GuiGraphicsExtractor g, DeltaTracker delta) {
        if (traceDraw) {
            traceDraw = false;
            CountryRoads.LOG.info("CR-HUD-LAYER drawn");
        }
        PathHud.draw(g, delta);
    }
}
