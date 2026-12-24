package me.jamino.plumetest;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.DeviceInfo;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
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
 * Times every way of drawing each effect from the same places. The player stays in one place on the map: the
 * effect is put where the view has it, so that the world behind it costs the same throughout. Every combination
 * is timed in several short blocks in turn, so that a machine that warms up slows all of them alike.
 */
final class Benchmark {
    private static final double WARM_UP = Double.parseDouble(System.getProperty("plumetest.warmUp", "0.5"));
    private static final double MEASURE = Double.parseDouble(System.getProperty("plumetest.measure", "1.2"));
    private static final int WARM_UP_FRAMES = Integer.getInteger("plumetest.warmUpFrames", 40);
    private static final int MEASURE_FRAMES = Integer.getInteger("plumetest.measureFrames", 60);
    private static final int ROUNDS = Integer.getInteger("plumetest.rounds", 3);
    /** The GPU work is also done this many times over, so that its cost shows in the frame time as well. */
    private static final int REPEATS = Integer.getInteger("plumetest.repeats", 8);

    private record Case(TestEffect effect, View view, int method, int repeats) {
        String methodName() { return method < 0 ? "off" : effect.methods().get(method); }
        String title() { return effect.name() + ", " + view.name(); }
    }

    private static final class Samples {
        final List<Double> gpu = new ArrayList<>();
        final List<Double> frame = new ArrayList<>();
        String detail = "";
    }

    private final List<TestEffect> effects;
    private final GpuTimer timer;
    private final List<Case> order = new ArrayList<>();
    private final Map<Case, Samples> results = new LinkedHashMap<>();
    private final Path directory;

    private final boolean vsync;
    private final int framerateLimit;
    private final InactivityFpsLimit inactivityLimit;
    private final boolean pauseOnLostFocus;
    private boolean restored;

    private final Vec3 home;
    private final float yaw;
    private final float pitch;
    private final boolean flying;
    private int block = -1;
    private long blockStart;
    private long measureStart;
    private int blockFrames;
    private int measuredFrames;
    private long lastFrame;

    Benchmark(Minecraft minecraft, List<TestEffect> effects, GpuTimer timer) {
        this.effects = effects;
        this.timer = timer;
        for (TestEffect effect : effects) {
            for (View view : effect.views()) {
                List<Case> cases = new ArrayList<>();
                for (int method = -1; method < effect.methods().size(); method++) cases.add(new Case(effect, view, method, 1));
                for (int method = 0; method < effect.methods().size(); method++) cases.add(new Case(effect, view, method, REPEATS));
                for (Case each : cases) results.put(each, new Samples());
                for (int round = 0; round < ROUNDS; round++) order.addAll(round % 2 == 0 ? cases : cases.reversed());
            }
        }
        directory = FabricLoader.getInstance().getGameDir().resolve("plume-test")
                .resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss")));
        home = minecraft.player.position();
        yaw = minecraft.player.getYRot();
        pitch = minecraft.player.getXRot();
        flying = minecraft.player.isSpectator();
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
            order.get(block).effect().reset();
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

        Vector3d camera = current.view().cameraAt((now - blockStart) / 1e9);
        aim(minecraft, current.view(), camera, current.effect().lift(), new Vector3d(home.x, home.y, home.z));
        timer.expect(measureStart == 0 ? nanos -> {} : nanos -> samples.gpu.add(nanos / 1e6));
        if (current.method() < 0) {
            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
            timer.begin(encoder);
            timer.end(encoder);
        } else {
            current.effect().draw(current.method(), new Frame(minecraft.gameRenderer.mainRenderTarget(), viewProjection,
                    state.projectionMatrix.m11(), camera, now / 1e9 % 100_000, state.fogData.color), current.repeats(), timer);
            samples.detail = current.effect().detail();
        }
        if (measuredFrames == 1) saveImage(minecraft);
        if (blockFrames == 1) {
            minecraft.player.sendOverlayMessage(Component.literal((block + 1) + " of " + order.size() + ": " + current.title()
                    + ", " + current.methodName()));
        }
        return true;
    }

    /**
     * Turns the player towards what the view looks at, and lifts them to where the ground is as far below as it is
     * under the view. They stay in one place on the map: only the effect moves past them.
     */
    static void aim(Minecraft minecraft, View view, Vector3d camera, double lift, Vector3d home) {
        LocalPlayer player = minecraft.player;
        Vector3d to = new Vector3d(view.target()).sub(view.camera());
        player.setYRot((float) -Math.toDegrees(Math.atan2(to.x, to.z)));
        player.setXRot(Math.max((float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z))), -40));
        player.yRotO = player.getYRot();
        player.xRotO = player.getXRot();
        if (!player.isSpectator()) return;
        player.setDeltaMovement(Vec3.ZERO);
        player.setPos(home.x, camera.y + lift - player.getEyeHeight(), home.z);
        player.setOldPosAndRot();
    }

    /** The first block of every combination has a picture taken of the world, to compare how they look. */
    private void saveImage(Minecraft minecraft) {
        Case done = order.get(block);
        if (done.repeats() != 1 || order.indexOf(done) != block) return;
        String name = (done.title() + " - " + done.methodName()).replaceAll("[^a-z0-9]+", "-") + ".png";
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
        minecraft.player.setXRot(pitch);
        if (flying) minecraft.player.setPos(home);
        DeviceInfo device = RenderSystem.getDevice().getDeviceInfo();
        StringBuilder text = new StringBuilder();
        text.append("WynnVista effects test\n")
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
        text.append("\n\nAll times are in milliseconds. \"GPU\" is measured on the GPU around the effect alone. \"Under load\" is the same with\n")
                .append("the effect drawn ").append(REPEATS).append(" times over, for one of them: a GPU with little to do may run slower. \"From frames\" is how\n")
                .append("much longer whole frames took for it, for one of them; it only means something when the GPU sets the frame rate.\n");
        for (TestEffect effect : effects) {
            for (View view : effect.views()) report(text, effect, view);
        }
        try {
            Files.createDirectories(directory);
            Files.writeString(directory.resolve("results.txt"), text);
            minecraft.player.sendOverlayMessage(Component.literal("Test done. K changes how it is drawn, L the effect, J runs it again"));
        } catch (IOException e) {
            PlumeTest.LOGGER.error("Could not save the results", e);
        }
        PlumeTest.LOGGER.info("Results saved in {}\n{}", directory, text);
        if (Boolean.getBoolean("plumetest.exit")) minecraft.stop();
    }

    private void report(StringBuilder text, TestEffect effect, View view) {
        double base = median(results.get(new Case(effect, view, -1, 1)).frame);
        text.append(String.format(Locale.ROOT, "%n%s, %s (frame without it %.2f)%n", effect.name(), view.name(), base));
        text.append(String.format(Locale.ROOT, "  %-28s %8s %8s %8s %11s %12s %8s  %s%n", "", "GPU", "GPU 95%", "GPU max", "under load",
                "from frames", "frame", "how"));
        for (int method = 0; method < effect.methods().size(); method++) {
            Samples once = results.get(new Case(effect, view, method, 1));
            Samples many = results.get(new Case(effect, view, method, REPEATS));
            text.append(String.format(Locale.ROOT, "  %-28s %8.3f %8.3f %8.3f %11.3f %12.3f %8.2f  %s, %d samples%n", effect.methods().get(method),
                    median(once.gpu), percentile(once.gpu, 0.95), percentile(once.gpu, 1), median(many.gpu) / REPEATS,
                    (median(many.frame) - base) / REPEATS, median(once.frame), once.detail, once.gpu.size()));
        }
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
