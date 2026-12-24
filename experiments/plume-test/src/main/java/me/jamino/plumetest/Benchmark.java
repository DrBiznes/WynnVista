package me.jamino.plumetest;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceInfo;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Times every way of drawing the plume from the same places. The player stays where they are: the plume is
 * put at each distance from them, so that the world behind it costs the same throughout. Every combination
 * is timed in several short blocks in turn, so that a machine that warms up slows all of them alike.
 */
final class Benchmark {
    private static final double WARM_UP = Double.parseDouble(System.getProperty("plumetest.warmUp", "0.5"));
    private static final double MEASURE = Double.parseDouble(System.getProperty("plumetest.measure", "1.2"));
    private static final int WARM_UP_FRAMES = Integer.getInteger("plumetest.warmUpFrames", 40);
    private static final int MEASURE_FRAMES = Integer.getInteger("plumetest.measureFrames", 60);
    private static final int ROUNDS = Integer.getInteger("plumetest.rounds", 3);
    /** The GPU work is also done this many times over, so that its cost shows in the frame time as well. */
    private static final int REPEATS = 8;

    /** Where the camera is from the vent; {@code speed} is in blocks a second, around the plume and past it. */
    private record View(String name, double distance, double speed) {}

    private static final View[] VIEWS = {
            new View("far, 1200 blocks", 1200, 0), new View("middle, 565 blocks", 565, 0),
            new View("middle, 565 blocks, flying past at 30 blocks/s", 565, 30),
            new View("close, 160 blocks", 160, 0), new View("very close, 65 blocks", 65, 0)};

    private record Case(View view, Method method, int repeats) {}

    private static final class Samples {
        final List<Double> gpu = new ArrayList<>();
        final List<Double> frame = new ArrayList<>();
        String detail = "";
        int pixels;
    }

    private final PlumeRenderer renderer;
    private final GpuTimer timer;
    private final List<Case> order = new ArrayList<>();
    private final Map<Case, Samples> results = new LinkedHashMap<>();
    private final Path directory;

    private final boolean vsync;
    private final int framerateLimit;
    private final InactivityFpsLimit inactivityLimit;
    private final boolean pauseOnLostFocus;
    private boolean restored;

    private final float yaw;
    private int block = -1;
    private long blockStart;
    private long measureStart;
    private int blockFrames;
    private int measuredFrames;
    private long lastFrame;

    Benchmark(Minecraft minecraft, PlumeRenderer renderer, GpuTimer timer) {
        this.renderer = renderer;
        this.timer = timer;
        for (View view : VIEWS) {
            List<Case> cases = new ArrayList<>();
            for (Method method : Method.values()) cases.add(new Case(view, method, 1));
            for (Method method : Method.values()) if (method != Method.OFF) cases.add(new Case(view, method, REPEATS));
            for (Case each : cases) results.put(each, new Samples());
            for (int round = 0; round < ROUNDS; round++) order.addAll(round % 2 == 0 ? cases : cases.reversed());
        }
        directory = FabricLoader.getInstance().getGameDir().resolve("plume-test")
                .resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss")));
        yaw = minecraft.player.getYRot();
        Options options = minecraft.options;
        vsync = options.enableVsync().get();
        framerateLimit = options.framerateLimit().get();
        inactivityLimit = options.inactivityFpsLimit().get();
        pauseOnLostFocus = options.pauseOnLostFocus;
        options.enableVsync().set(false);
        options.framerateLimit().set(260);
        options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
        options.pauseOnLostFocus = false;
    }

    /** Puts back the settings the test changed. */
    void restore(Minecraft minecraft) {
        if (restored) return;
        restored = true;
        Options options = minecraft.options;
        options.enableVsync().set(vsync);
        options.framerateLimit().set(framerateLimit);
        options.inactivityFpsLimit().set(inactivityLimit);
        options.pauseOnLostFocus = pauseOnLostFocus;
    }

    /** Draws and times one frame. Returns false once the test is over. */
    boolean frame(Minecraft minecraft, Matrix4f viewProjection, CameraRenderState state, long now) {
        boolean measuring = block >= 0 && measureStart != 0;
        if (measuring && now - measureStart >= MEASURE * 1e9 && measuredFrames >= MEASURE_FRAMES) measuring = false;
        if (block < 0 || measureStart != 0 && !measuring) {
            block++;
            if (block == order.size()) {
                finish(minecraft);
                return false;
            }
            renderer.forgetPictures();
            blockStart = now;
            blockFrames = 0;
            measureStart = 0;
            measuredFrames = 0;
        }
        Case current = order.get(block);
        Samples samples = results.get(current);
        if (measureStart == 0 && now - blockStart >= WARM_UP * 1e9 && blockFrames >= WARM_UP_FRAMES) {
            measureStart = now;
        } else if (measureStart != 0) {
            samples.frame.add((now - lastFrame) / 1e6);
            measuredFrames++;
        }
        lastFrame = now;
        blockFrames++;

        Vector3d camera = cameraAt(current.view(), (now - blockStart) / 1e9);
        aim(minecraft, camera);
        timer.expect(measureStart == 0 ? nanos -> {} : nanos -> samples.gpu.add(nanos / 1e6));
        renderer.draw(current.method(), new PlumeRenderer.Frame(minecraft.gameRenderer.mainRenderTarget(), viewProjection,
                state.projectionMatrix.m11(), camera, now / 1e9 % 100_000, state.fogData.color), current.repeats(), timer);
        samples.detail = renderer.detail();
        samples.pixels = renderer.drawnPixels();
        if (measuredFrames == 1) saveImage(minecraft);
        if (blockFrames == 1) {
            minecraft.player.sendOverlayMessage(Component.literal("Plume test " + (block + 1) + " of " + order.size()
                    + ": " + current.view().name() + ", " + current.method().label()));
        }
        return true;
    }

    /** The plume stands in the direction the player looked when the test began. */
    private Vector3d cameraAt(View view, double seconds) {
        double angle = Math.toRadians(yaw) + (view.speed() == 0 ? 0 : view.speed() * seconds / view.distance());
        return new Vector3d(Math.sin(angle) * view.distance(), 20, -Math.cos(angle) * view.distance());
    }

    /** Turns the player to the middle of the smoke, or as far up as keeps the vent near the edge of the view. */
    private void aim(Minecraft minecraft, Vector3d camera) {
        Vector3d to = new Vector3d(Plume.MIDDLE).sub(camera);
        float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z)));
        minecraft.player.setYRot((float) -Math.toDegrees(Math.atan2(to.x, to.z)));
        minecraft.player.setXRot(Math.max(pitch, -40));
        minecraft.player.yRotO = minecraft.player.getYRot();
        minecraft.player.xRotO = minecraft.player.getXRot();
    }

    /** The first block of every combination has a picture taken of the world, to compare how they look. */
    private void saveImage(Minecraft minecraft) {
        Case done = order.get(block);
        if (done.repeats() != 1 || order.indexOf(done) != block) return;
        String name = (done.view().name() + " - " + done.method().label()).replaceAll("[^a-z0-9]+", "-") + ".png";
        Screenshot.takeScreenshot(minecraft.gameRenderer.mainRenderTarget(), image -> write(image, name));
    }

    private void write(NativeImage image, String name) {
        try (image) {
            Files.createDirectories(directory);
            image.writeToFile(directory.resolve(name));
        } catch (IOException e) {
            PlumeTest.LOGGER.error("Could not save {}", name, e);
        }
    }

    private void finish(Minecraft minecraft) {
        restore(minecraft);
        minecraft.player.setYRot(yaw);
        minecraft.player.setXRot(-15);
        DeviceInfo device = RenderSystem.getDevice().getDeviceInfo();
        StringBuilder text = new StringBuilder();
        text.append("WynnVista plume test\n")
                .append("GPU: ").append(device.name()).append(" (").append(device.vendorName()).append(")\n")
                .append("Graphics API: ").append(device.backendName()).append(", ").append(device.driverInfo()).append('\n')
                .append("System: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version")).append('\n')
                .append("Image: ").append(minecraft.gameRenderer.mainRenderTarget().width).append(" x ")
                .append(minecraft.gameRenderer.mainRenderTarget().height).append('\n')
                .append("Render distance: ").append(minecraft.options.renderDistance().get()).append(" chunks\n")
                .append("Timestamp period: ").append(device.timestampPeriod()).append(" ns, lost: ").append(timer.lost()).append('\n')
                .append("Mods: ");
        for (String mod : List.of("distanthorizons", "wynniris", "iris", "sodium", "wynntils")) {
            FabricLoader.getInstance().getModContainer(mod).ifPresent(found -> text.append(mod).append(' ')
                    .append(found.getMetadata().getVersion().getFriendlyString()).append("  "));
        }
        text.append("\n\nAll times are in milliseconds. \"GPU\" is measured on the GPU around the plume alone. \"From frames\" is how\n")
                .append("much longer a whole frame took with the plume drawn ").append(REPEATS).append(" times over, divided by ").append(REPEATS)
                .append("; it only means something\nwhen the GPU, not the CPU, sets the frame rate.\n");
        for (View view : VIEWS) {
            Samples off = results.get(new Case(view, Method.OFF, 1));
            double base = median(off.frame);
            text.append(String.format(Locale.ROOT, "%n%s (frame without plume %.2f)%n", view.name(), base));
            text.append(String.format(Locale.ROOT, "  %-24s %9s %9s %9s %12s %9s %9s  %s%n", "", "GPU", "GPU 95%", "GPU max", "from frames", "frame", "frame 99%", "how"));
            for (Method method : Method.values()) {
                if (method == Method.OFF) continue;
                Samples once = results.get(new Case(view, method, 1));
                Samples many = results.get(new Case(view, method, REPEATS));
                text.append(String.format(Locale.ROOT, "  %-24s %9.3f %9.3f %9.3f %12.3f %9.2f %9.2f  %s, box %d px, %d samples%n", method.label(),
                        median(once.gpu), percentile(once.gpu, 0.95), percentile(once.gpu, 1), (median(many.frame) - base) / REPEATS,
                        median(once.frame), percentile(once.frame, 0.99), once.detail, once.pixels, once.gpu.size()));
            }
            text.append(String.format(Locale.ROOT, "  timer around nothing: %.3f%n", median(off.gpu)));
        }
        try {
            Files.createDirectories(directory);
            Files.writeString(directory.resolve("results.txt"), text);
            minecraft.player.sendOverlayMessage(Component.literal("Plume test done. K changes the plume, J runs it again"));
        } catch (IOException e) {
            PlumeTest.LOGGER.error("Could not save the results", e);
        }
        PlumeTest.LOGGER.info("Results saved in {}\n{}", directory, text);
        if (Boolean.getBoolean("plumetest.exit")) minecraft.stop();
    }

    private static double median(List<Double> values) {
        return percentile(values, 0.5);
    }

    private static double percentile(List<Double> values, double share) {
        if (values.isEmpty()) return Double.NaN;
        double[] sorted = values.stream().mapToDouble(Double::doubleValue).toArray();
        Arrays.sort(sorted);
        return sorted[(int) Math.round((sorted.length - 1) * share)];
    }
}
