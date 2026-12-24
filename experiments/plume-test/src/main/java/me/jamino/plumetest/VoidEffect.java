package me.jamino.plumetest;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import org.joml.Vector3d;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/** The painted sky and the floating islands under the Sky Islands: the islands walked through by every pixel, or as models. */
final class VoidEffect extends BoxEffect {
    /** Blocks past the box over which the void runs on for a viewer inside it. */
    private static final double SKIRT = 32_000;
    private static final double FLOOR = -40;
    private static final double PERIOD = 8192;
    private static final double CYCLE = 1600;
    private static final int TEXELS = Isles.CELLS;
    private static final int MOST_ISLES = 4096;
    /** Shares of the painted sky that are brought up to date in turn, one a frame, by way of drawing. */
    private static final int[] SLICES = {8, 8, 32};
    /** Where the murk leaves less than a fiftieth of an island's colour. */
    private static final double MURKY = 3556;

    private final Shader today = Shader.of("today/sky_islands_void", "uSceneDepth", "uBake");
    private final Shader withModels = Shader.of("void_with_models", "uSceneDepth", "uBake", "uIsles");
    private final RenderPipeline bakePass = Gpu.pipeline("today/sky_islands_void_bake", Gpu.REPLACE, BLOCKS, "uNoise");
    private final RenderPassLayout islesLayout = RenderPassLayout.simple("Isles", GpuFormat.RGBA16_FLOAT, GpuFormat.D32_FLOAT);
    private final RenderPipeline islesPass = Gpu.mesh("isles", Gpu.REPLACE, new String[] {"Effect"}, "uQuads", "uPlaces", "uThick");
    private final Gpu.Image sky = Gpu.target("sky art", TEXELS, TEXELS * 5);
    private final Isles models = new Isles();
    private final Gpu.Image places = Gpu.list("isle places", GpuFormat.RGBA32_FLOAT, 256, MOST_ISLES / 256);
    private final List<int[]> draws = new ArrayList<>();
    private Gpu.Image isles;
    private Gpu.Image islesDepth;
    private int slice = -1;
    private int faces;

    VoidEffect() {
        super(new Vector3d(VoidCloudsEffect.LOW.x - SKIRT, FLOOR, VoidCloudsEffect.LOW.z - SKIRT),
                new Vector3d(VoidCloudsEffect.HIGH.x + SKIRT, 1, VoidCloudsEffect.HIGH.z + SKIRT));
    }

    @Override public String name() { return "void"; }
    @Override public List<String> methods() { return List.of("today", "islands as models", "models, slower sky"); }
    @Override public double lift() { return 200; }

    @Override
    public List<View> views() {
        return List.of(new View("looking down", new Vector3d(1180, 90, -4620), new Vector3d(1240, 20, -4540)),
                new View("over the edge, flying", new Vector3d(1180, 60, -4620), new Vector3d(1240, 40, -4590), new Vector3d(20, 0, 10)),
                new View("straight down", new Vector3d(1180, 90, -4620), new Vector3d(1190, 40, -4615)));
    }

    @Override protected Shader shader(int method) { return method == 0 ? today : withModels; }
    @Override protected int scale(int method) { return 1; }
    @Override public void reset() { slice = -1; }
    @Override protected void drawn(int method) { slice = (slice + 1) % SLICES[method]; }
    @Override public String detail() { return faces == 0 ? super.detail() : draws.size() + " draws, " + faces + " faces"; }

    @Override
    protected void uniforms(Std140Builder data, int method, Frame frame) {
        Vector3d camera = frame.camera();
        data.putVec3((float) (FLOOR - camera.y), 0, 0)
                .putVec2((float) (VoidCloudsEffect.LOW.x - camera.x), (float) (VoidCloudsEffect.LOW.z - camera.z))
                .putVec2((float) (VoidCloudsEffect.HIGH.x - camera.x), (float) (VoidCloudsEffect.HIGH.z - camera.z))
                .putFloat(1)
                .putVec2(wrap(camera.x, PERIOD), wrap(camera.z, PERIOD))
                .putFloat((float) (frame.seconds() / CYCLE % 1)).putFloat((float) (frame.seconds() / (4 * CYCLE) % 1))
                .putFloat(Light.GLOW).putVec4(1, 2, 3, method == 0 ? 4 : -1).putFloat(1).putFloat(1)
                .putMat4f(frame.viewProjection()).putFloat(pixelAngle(frame));
    }

    private static float pixelAngle(Frame frame) {
        return 2 / (frame.projectionScaleY() * frame.world().height);
    }

    /** Lists the islands in view, the nearest level first, and which of their sides can be seen. */
    @Override
    protected void prepare(CommandEncoder encoder, int method, Frame frame) {
        draws.clear();
        faces = 0;
        if (method == 0) return;
        int width = frame.world().width;
        int height = frame.world().height;
        if (isles == null || isles.width() != width || isles.height() != height) {
            if (isles != null) {
                isles.close();
                islesDepth.close();
            }
            isles = Gpu.target("isles", width, height);
            islesDepth = Gpu.target("isles depth", width, height, GpuFormat.D32_FLOAT);
        }
        Vector3d camera = frame.camera();
        double period = Isles.CELLS * Isles.CELL;
        double homeX = Math.floor(camera.x / period) * period - camera.x;
        double homeZ = Math.floor(camera.z / period) * period - camera.z;
        float angle = pixelAngle(frame);
        ByteBuffer list = ByteBuffer.allocate(MOST_ISLES * 16).order(ByteOrder.LITTLE_ENDIAN);
        int count = 0;
        for (Isles.Isle isle : models.isles) {
            double size = isle.size() * Isles.CELL;
            double top = FLOOR - Isles.TOP[isle.level()] - camera.y;
            double bottom = top - Isles.HEIGHT[isle.level()];
            for (int tile = 0; tile < 25 && count < MOST_ISLES; tile++) {
                double x = homeX + isle.x() * Isles.CELL + (tile % 5 - 2) * period;
                double z = homeZ + isle.z() * Isles.CELL + (tile / 5 - 2) * period;
                double nearest = Math.sqrt(square(outside(x, size)) + square(outside(z, size)) + top * top);
                double slant = nearest / -top;
                double pixels = Isles.CELL / (slant * nearest * angle);
                if (Isles.TOP[isle.level()] * (slant - 1) > MURKY || pixels < 0.35) continue;
                if (Plume.project(frame.viewProjection(), new Vector3d(x, bottom, z), new Vector3d(x + size, top, z + size), width, height) == null) continue;
                int detail = pixels > 2 ? 0 : 1;
                list.putFloat((float) x).putFloat((float) z).putFloat(isle.x()).putFloat(isle.z());
                boolean[] seen = {true, x + size > 0, x < 0, z + size > 0, z < 0};
                for (int direction = 0; direction < Isles.DIRECTIONS; direction++) {
                    int amount = isle.count()[detail][direction];
                    if (!seen[direction] || amount == 0) continue;
                    draws.add(new int[] {isle.first()[detail][direction] * 6, amount * 6, count});
                    faces += amount;
                }
                count++;
            }
        }
        Gpu.fill(encoder, places, list.array(), Math.max(1, (count + 255) / 256));
    }

    /** Blocks from the camera, at 0, to a stretch from {@code low} that is {@code size} long. */
    private static double outside(double low, double size) {
        return Math.max(0, Math.max(low, -low - size));
    }

    private static double square(double value) { return value * value; }

    @Override
    protected void bake(CommandEncoder encoder, int method, Frame frame) {
        int rows = TEXELS * (method == 0 ? 5 : 4);
        int share = rows / SLICES[method];
        Plume.Rect part = slice < 0 ? new Plume.Rect(0, 0, TEXELS, rows) : new Plume.Rect(0, slice * share, TEXELS, (slice + 1) * share);
        Gpu.draw(encoder, bakePass, Gpu.SMOKE, sky.view(), part, pass -> {
            pass.setUniform("Scene", scene);
            pass.setUniform("Effect", effect);
            bindNoise(pass);
        });
        if (method == 0) return;
        Gpu.drawMeshes(encoder, islesPass, islesLayout, isles.view(), islesDepth.view(),
                new Plume.Rect(0, 0, isles.width(), isles.height()), draws, pass -> {
                    pass.setUniform("Effect", effect);
                    pass.setUniform("uQuads", models.quads.view(), Gpu.nearest());
                    pass.setUniform("uPlaces", places.view(), Gpu.nearest());
                    pass.setUniform("uThick", models.thickness.view(), Gpu.nearest());
                });
    }

    @Override
    protected void bind(RenderPass pass, int method) {
        pass.setUniform("uBake", sky.view(), Gpu.nearest());
        if (method != 0) pass.setUniform("uIsles", isles.view(), Gpu.nearest());
    }
}
