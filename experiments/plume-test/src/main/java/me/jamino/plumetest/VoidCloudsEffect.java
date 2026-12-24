package me.jamino.plumetest;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Vector3d;

import java.util.Arrays;
import java.util.List;

/** The square clouds over the Sky Islands void: found by a walk along every pixel's ray, or drawn as real cuboids. */
final class VoidCloudsEffect extends BoxEffect {
    static final Vector3d LOW = new Vector3d(560, 0, -5056);
    static final Vector3d HIGH = new Vector3d(1808, 24, -4192);
    private static final double PERIOD = 2048;
    private static final double CLOUD_Y = 4;
    private static final double CYCLE = 6400;
    private static final int COLUMNS = 256;
    private static final int COLUMN = 8;
    /** Frames over which the CPU goes over all columns to find those with cloud. */
    private static final int SLICES = 32;
    private static final int REACH = 520;
    /** As in the shader, a little lower: a cloud that forms before the next look is in the list already. */
    private static final double COVER = 0.60 - 0.01;

    private final Shader today = Shader.of("today/sky_islands_void_clouds", "uSceneDepth", "uNoise", "uBake");
    private final RenderPipeline bakePass = Gpu.pipeline("today/sky_islands_void_clouds_bake", Gpu.REPLACE, BLOCKS, "uNoise");
    private final RenderPipeline blocks = Gpu.mesh("cloud_blocks", Gpu.OVER_WORLD, BLOCKS, "uList", "uBake");
    private final Gpu.Image cover = Gpu.target("cloud cover", COLUMNS, COLUMNS);
    private final Gpu.Image list = Gpu.list("cloud list", GpuFormat.RGBA8_UNORM, COLUMNS, 64);
    private final Noise noise = new Noise();
    private final boolean[] cloudy = new boolean[COLUMNS * COLUMNS * 2];
    private final byte[] entries = new byte[COLUMNS * 64 * 4];
    private int slice = -1;
    private int count;

    VoidCloudsEffect() {
        super(LOW, HIGH);
    }

    @Override public String name() { return "void-clouds"; }
    @Override public List<String> methods() { return List.of("today", "real cubes"); }
    /** Nothing of the test world may hide the void. */
    @Override public double lift() { return 200; }

    @Override
    public List<View> views() {
        return List.of(new View("looking down", new Vector3d(1180, 90, -4620), new Vector3d(1240, 20, -4540)),
                new View("just above, flying", new Vector3d(1180, 34, -4620), new Vector3d(1300, 14, -4500), new Vector3d(20, 0, 20)),
                new View("among them", new Vector3d(1180, 13, -4620), new Vector3d(1300, 13, -4520)));
    }

    @Override protected Shader shader(int method) { return today; }
    @Override protected int scale(int method) { return 1; }

    @Override
    protected void uniforms(Std140Builder data, int method, Frame frame) {
        Vector3d camera = frame.camera();
        data.putVec3((float) (-40 - camera.y), (float) (CLOUD_Y - camera.y), 0)
                .putVec2((float) (LOW.x - camera.x), (float) (LOW.z - camera.z))
                .putVec2((float) (HIGH.x - camera.x), (float) (HIGH.z - camera.z))
                .putFloat(1)
                .putVec2(wrap(camera.x, PERIOD), wrap(camera.z, PERIOD))
                .putFloat((float) phase(frame))
                .putVec3(Light.X, Light.Y, Light.Z).putVec3(Light.RED, Light.GREEN, Light.BLUE)
                .putVec3(Light.SKY_RED, Light.SKY_GREEN, Light.SKY_BLUE).putFloat(Light.GLOW)
                .putMat4f(frame.viewProjection());
    }

    private static double phase(Frame frame) {
        return frame.seconds() / CYCLE % 1;
    }

    @Override
    protected void prepare(CommandEncoder encoder, int method, Frame frame) {
        count = 0;
        if (method == 0) return;
        double phase = phase(frame);
        if (slice < 0) {
            for (slice = 0; slice < SLICES; slice++) look(phase);
            slice = 0;
        } else {
            look(phase);
            slice = (slice + 1) % SLICES;
        }
        sort(frame.camera(), phase);
        Gpu.fill(encoder, list, entries, Math.max(1, (count + COLUMNS - 1) / COLUMNS));
    }

    /** Finds which of some rows of columns hold cloud. */
    private void look(double phase) {
        int rows = COLUMNS / SLICES;
        for (int z = slice * rows; z < (slice + 1) * rows; z++) {
            for (int x = 0; x < COLUMNS; x++) {
                for (int set = 0; set < 2; set++) {
                    double u = ((x + 0.5) * COLUMN + set * 4.5) / PERIOD;
                    double v = ((z + 0.5) * COLUMN + set * 4.5) / PERIOD;
                    double most = 0.62 * noise.at(u * 4, v * 4, 0.37 + 8 * phase);
                    cloudy[(z * COLUMNS + x) * 2 + set] = most + 0.38 > COVER && most + 0.38 * noise.at(u, v, 0.71 + 4 * phase) > COVER;
                }
            }
        }
    }

    /** Lists the cloudy columns within reach, the nearest first: a nearer cuboid then hides those behind it before they are drawn. */
    private void sort(Vector3d camera, double phase) {
        double middleX = (camera.x + phase * PERIOD) / COLUMN;
        double middleZ = camera.z / COLUMN;
        int[] starts = new int[REACH / 4 + 2];
        int[] distances = new int[cloudy.length];
        for (int i = 0; i < cloudy.length; i++) {
            distances[i] = -1;
            if (!cloudy[i]) continue;
            double x = (i / 2 % COLUMNS + 0.5 + i % 2 * 0.5 - middleX) / COLUMNS;
            double z = (i / 2 / COLUMNS + 0.5 + i % 2 * 0.5 - middleZ) / COLUMNS;
            double distance = Math.hypot(x - Math.rint(x), z - Math.rint(z)) * COLUMNS * COLUMN;
            if (distance >= REACH) continue;
            distances[i] = (int) (distance / 4);
            starts[distances[i] + 1]++;
        }
        for (int i = 1; i < starts.length; i++) starts[i] += starts[i - 1];
        count = Math.min(starts[starts.length - 1], entries.length / 4);
        Arrays.fill(entries, (byte) 0);
        for (int i = 0; i < cloudy.length; i++) {
            if (distances[i] < 0) continue;
            int at = starts[distances[i]]++ * 4;
            if (at >= entries.length) continue;
            entries[at] = (byte) (i / 2 % COLUMNS);
            entries[at + 1] = (byte) (i / 2 / COLUMNS);
            entries[at + 2] = (byte) (i % 2);
        }
    }

    @Override
    protected void bake(CommandEncoder encoder, int method, Frame frame) {
        Gpu.draw(encoder, bakePass, Gpu.SMOKE, cover.view(), new Plume.Rect(0, 0, COLUMNS, COLUMNS), pass -> {
            pass.setUniform("Scene", scene);
            pass.setUniform("Effect", effect);
            bindNoise(pass);
        });
    }

    @Override
    protected boolean drawOwn(CommandEncoder encoder, int method, Frame frame, Plume.Rect rect) {
        if (method == 0) return false;
        Gpu.drawMesh(encoder, blocks, RenderPassLayouts.COLOR_DEPTH, frame.world().getColorTextureView(), frame.world().getDepthTextureView(),
                false, rect, count * 18, pass -> {
                    pass.setUniform("Scene", scene);
                    pass.setUniform("Effect", effect);
                    pass.setUniform("uList", list.view(), Gpu.nearest());
                    pass.setUniform("uBake", cover.view(), Gpu.nearest());
                });
        return true;
    }

    @Override public String detail() { return count > 0 ? "full resolution, " + count + " cubes" : super.detail(); }

    @Override
    protected void bind(RenderPass pass, int method) {
        bindNoise(pass);
        pass.setUniform("uBake", cover.view(), Gpu.nearest());
    }
}
