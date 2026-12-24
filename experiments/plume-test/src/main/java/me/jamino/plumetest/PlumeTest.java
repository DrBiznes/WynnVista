package me.jamino.plumetest;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Entry point of the test. In a singleplayer world it runs the timing by itself a while after joining, then
 * leaves a plume standing in front of the player: K changes how it is drawn, J runs the timing again.
 */
public final class PlumeTest {
    static final Logger LOGGER = LoggerFactory.getLogger("Plume Test");
    /** Long enough for the chunks around the player to be built, whose uploads would show in the timing. */
    private static final double START_AFTER = Double.parseDouble(System.getProperty("plumetest.startAfter", "20"));
    private static final double LOOK_DISTANCE = 565;

    private static PlumeRenderer renderer;
    private static GpuTimer timer;
    private static Benchmark benchmark;
    private static Object world;
    private static long joined;
    private static boolean ran;
    private static boolean failed;
    private static Method shown = Method.PICTURE_512;
    private static Vector3d vent;
    private static boolean switchDown;
    private static boolean runDown;

    private PlumeTest() {}

    /** Called on the render thread when the world image is finished. */
    public static void afterWorld(CameraRenderState camera) {
        Minecraft minecraft = Minecraft.getInstance();
        if (failed || minecraft.player == null || !minecraft.hasSingleplayerServer()) return;
        try {
            frame(minecraft, camera);
        } catch (RuntimeException e) {
            failed = true;
            LOGGER.error("The plume test stopped", e);
            if (benchmark != null) benchmark.restore(minecraft);
            minecraft.player.sendOverlayMessage(Component.literal("Plume test failed, see the log"));
        }
    }

    private static void frame(Minecraft minecraft, CameraRenderState camera) {
        long now = System.nanoTime();
        if (world != minecraft.level) {
            world = minecraft.level;
            joined = now;
            vent = null;
            if (TestWorld.PREPARE) TestWorld.prepare(minecraft);
            if (benchmark != null) {
                benchmark.restore(minecraft);
                benchmark = null;
            }
        }
        if (renderer == null) {
            renderer = new PlumeRenderer();
            timer = new GpuTimer();
        }
        Vector3d eye = new Vector3d(camera.pos.x, camera.pos.y, camera.pos.z);
        Matrix4f viewProjection = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix);

        boolean typing = minecraft.gui.screen() != null;
        boolean switchNow = !typing && InputConstants.isKeyDown(InputConstants.KEY_K);
        boolean runNow = !typing && InputConstants.isKeyDown(InputConstants.KEY_J);
        double waited = (now - joined) / 1e9;
        if (benchmark == null) {
            if (!ran && waited > START_AFTER && !typing || runNow && !runDown) {
                ran = true;
                benchmark = new Benchmark(minecraft, renderer, timer);
            } else if (!ran && !typing) {
                minecraft.player.sendOverlayMessage(Component.literal(
                        "Plume test starts in " + (int) Math.ceil(START_AFTER - waited) + " s, please leave the game alone"));
            } else if (switchNow && !switchDown) {
                shown = Method.values()[(shown.ordinal() + 1) % Method.values().length];
                renderer.forgetPictures();
                minecraft.player.sendOverlayMessage(Component.literal("Plume: " + shown.label()));
            }
        }
        switchDown = switchNow;
        runDown = runNow;

        if (benchmark != null) {
            if (benchmark.frame(minecraft, viewProjection, camera, now)) return;
            benchmark = null;
            vent = null;
            renderer.forgetPictures();
        }
        if (!ran) return;
        if (vent == null) {
            double yaw = Math.toRadians(camera.yRot);
            vent = new Vector3d(eye.x - Math.sin(yaw) * LOOK_DISTANCE, eye.y - 20, eye.z + Math.cos(yaw) * LOOK_DISTANCE);
        }
        renderer.draw(shown, new PlumeRenderer.Frame(minecraft.gameRenderer.mainRenderTarget(), viewProjection,
                camera.projectionMatrix.m11(), eye.sub(vent), now / 1e9 % 100_000, camera.fogData.color), 1, timer);
    }
}
