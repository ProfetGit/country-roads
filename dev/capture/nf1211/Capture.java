package crcapture;

import com.mojang.blaze3d.platform.NativeImage;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Dev-only frame grabber for 1.21.1 NeoForge. The camera datapack moves the player every cap.every ticks. */
@Mod(value = "crcapture", dist = Dist.CLIENT)
public final class Capture {
    static final Path DIR = Path.of(System.getProperty("cap.dir", "capture"));
    static final int FRAMES = Integer.getInteger("cap.frames", 10), EVERY = Math.max(1, Integer.getInteger("cap.every", 100));
    long lastTick = Long.MIN_VALUE;
    String at = "";
    int saved, still;

    public Capture() {
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Post e) -> frame(Minecraft.getInstance()));
    }

    void frame(Minecraft mc) {
        if (mc.level == null || mc.player == null || saved > FRAMES) return;
        mc.options.hideGui = true;
        long t = mc.level.getGameTime();
        if (t == lastTick) return;
        lastTick = t;
        // one frame per camera, taken once it has stayed there long enough for the chunks around it to draw
        String now = mc.player.position() + " " + mc.player.getYRot() + " " + mc.player.getXRot();
        still = now.equals(at) ? still + 1 : 0;
        at = now;
        if (saved == FRAMES) {
            mc.stop();
            saved++;
            return;
        }
        if (still != EVERY * 4 / 5) return;
        saved++;
        try (NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            Files.createDirectories(DIR);
            img.writeToFile(DIR.resolve(String.format("t%07d.png", t)));
        } catch (Exception x) {
            System.out.println("[crcapture] " + x);
        }
    }
}
