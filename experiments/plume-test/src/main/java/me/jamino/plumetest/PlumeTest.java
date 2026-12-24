package me.jamino.plumetest;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Entry point of the test. In a singleplayer world it runs the timing by itself a while after joining, then
 * leaves an effect standing around the player: L goes to the next effect, K changes how it is drawn, J runs the
 * timing again.
 */
public final class PlumeTest {
    static final Logger LOGGER = LoggerFactory.getLogger("Plume Test");
    /** Long enough for the chunks around the player to be built, whose uploads would show in the timing. */
    private static final double START_AFTER = Double.parseDouble(System.getProperty("plumetest.startAfter", "20"));

    private static List<TestEffect> effects;
    private static GpuTimer timer;
    private static Benchmark benchmark;
    private static Film film;
    private static Object world;
    private static long joined;
    private static boolean ran;
    private static boolean failed;
    private static int effect;
    private static int method = 1;
    /** Where the player was when the effect was put in front of them. */
    private static Vector3d place;
    private static boolean methodDown;
    private static boolean effectDown;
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
            place = null;
            if (TestWorld.PREPARE) TestWorld.prepare(minecraft);
            if (benchmark != null) {
                benchmark.restore(minecraft);
                benchmark = null;
            }
        }
        if (effects == null) {
            Gpu.noise();
            SceneDepth.register();
            effects = effects();
            timer = new GpuTimer();
        }
        Vector3d eye = new Vector3d(camera.pos.x, camera.pos.y, camera.pos.z);
        Matrix4f viewProjection = new Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix);
        SceneDepth.update(minecraft.gameRenderer.mainRenderTarget(), viewProjection);

        boolean typing = minecraft.gui.screen() != null;
        boolean methodNow = !typing && InputConstants.isKeyDown(InputConstants.KEY_K);
        boolean effectNow = !typing && InputConstants.isKeyDown(InputConstants.KEY_L);
        boolean runNow = !typing && InputConstants.isKeyDown(InputConstants.KEY_J);
        double waited = (now - joined) / 1e9;
        if (Film.WANTED && waited > START_AFTER) {
            if (film == null) film = new Film(minecraft, effects);
            if (!ran) ran = !film.frame(minecraft, viewProjection, camera, timer);
            return;
        }
        if (benchmark == null) {
            if (!ran && waited > START_AFTER && !typing || runNow && !runDown) {
                ran = true;
                benchmark = new Benchmark(minecraft, effects, timer);
            } else if (!ran && !typing) {
                minecraft.player.sendOverlayMessage(Component.literal(
                        "The test starts in " + (int) Math.ceil(START_AFTER - waited) + " s, please leave the game alone"));
            } else if (methodNow && !methodDown || effectNow && !effectDown) {
                if (effectNow) {
                    effect = (effect + 1) % effects.size();
                    place = null;
                } else {
                    method = (method + 1) % effects.get(effect).methods().size();
                }
                method = Math.min(method, effects.get(effect).methods().size() - 1);
                effects.get(effect).reset();
                minecraft.player.sendOverlayMessage(Component.literal(effects.get(effect).name() + ": " + effects.get(effect).methods().get(method)));
            }
        }
        methodDown = methodNow;
        effectDown = effectNow;
        runDown = runNow;

        if (benchmark != null) {
            if (benchmark.frame(minecraft, viewProjection, camera, now)) return;
            benchmark = null;
            place = null;
            for (TestEffect each : effects) each.reset();
        }
        if (!ran) return;
        // The effect stands around the player as in its first view, and they can fly about it.
        if (place == null) place = new Vector3d(eye);
        Vector3d inEffect = new Vector3d(eye).sub(place).add(effects.get(effect).views().getFirst().camera());
        timer.expect(nanos -> {});
        effects.get(effect).draw(method, new Frame(minecraft.gameRenderer.mainRenderTarget(), viewProjection,
                camera.projectionMatrix.m11(), inEffect, now / 1e9 % 100_000, camera.fogData.color), 1, timer);
    }

    /** The effects to test: all, or those named in {@code plumetest.effects}. */
    private static List<TestEffect> effects() {
        String wanted = System.getProperty("plumetest.effects", "");
        List<TestEffect> all = new ArrayList<>(List.of(new PlumeEffect(), new LavaFogEffect(), new MistEffect(), new VoidCloudsEffect(), new VoidEffect()));
        if (SceneDepth.DISTANT_HORIZONS) all.add(new SceneDepth.Cost());
        return wanted.isEmpty() ? all : all.stream().filter(each -> List.of(wanted.split(",")).contains(each.name())).toList();
    }
}
