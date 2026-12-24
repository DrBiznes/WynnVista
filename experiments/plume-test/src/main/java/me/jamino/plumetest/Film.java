package me.jamino.plumetest;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * With {@code plumetest.film}, saves the frames of a flight past each effect in place of timing it, once for every way
 * of drawing it. Time goes by evenly however long a frame takes: 60 frames a second, every second one saved.
 */
final class Film {
    static final boolean WANTED = Boolean.getBoolean("plumetest.film");
    private static final int LENGTH = Integer.getInteger("plumetest.filmFrames", 480);
    private static final int WARM_UP = 40;

    private final List<TestEffect> effects;
    private final Path directory = FabricLoader.getInstance().getGameDir().resolve("plume-film");
    private final Vector3d home;
    private int effect;
    private int method;
    private int frame = -WARM_UP;

    Film(Minecraft minecraft, List<TestEffect> effects) {
        this.effects = effects;
        home = new Vector3d(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ());
    }

    /** Draws one frame. Returns false once the film is over. */
    boolean frame(Minecraft minecraft, Matrix4f viewProjection, CameraRenderState state, GpuTimer timer) {
        if (frame == LENGTH) {
            frame = -WARM_UP;
            method++;
            if (method == effects.get(effect).methods().size()) {
                method = 0;
                effect++;
            }
            if (effect == effects.size()) {
                PlumeTest.LOGGER.info("Film saved in {}", directory);
                if (Boolean.getBoolean("plumetest.exit")) minecraft.stop();
                return false;
            }
        }
        TestEffect current = effects.get(effect);
        if (frame == -WARM_UP) current.reset();
        View view = current.flight();
        Vector3d camera = view.cameraAt(Math.max(frame, 0) / 60.0);
        Benchmark.aim(minecraft, view, camera, current.lift(), home);
        timer.expect(nanos -> {});
        current.draw(method, new Frame(minecraft.gameRenderer.mainRenderTarget(), viewProjection, state.projectionMatrix.m11(), camera,
                1000 + frame / 60.0, state.fogData.color), 1, timer);
        if (frame >= 0 && frame % 2 == 0) {
            Path file = directory.resolve(String.format("%s-%d-%04d.png", current.name(), method, frame / 2));
            Screenshot.takeScreenshot(minecraft.gameRenderer.mainRenderTarget(), image -> write(image, file));
        }
        frame++;
        return true;
    }

    private static void write(NativeImage image, Path file) {
        try (image) {
            Files.createDirectories(file.getParent());
            image.writeToFile(file);
        } catch (IOException e) {
            PlumeTest.LOGGER.error("Could not save {}", file, e);
        }
    }
}
