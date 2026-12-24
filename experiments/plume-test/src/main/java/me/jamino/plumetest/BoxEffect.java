package me.jamino.plumetest;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/** An effect drawn by a fragment shader over the part of the view its box covers. */
abstract class BoxEffect implements TestEffect {
    private static final double HALF_RESOLUTION_COVERAGE = 0.12;
    protected static final String[] BLOCKS = {"Scene", "Effect"};
    private static final RenderPipeline COMPOSITE =
            Gpu.pipeline("composite_effect", Gpu.OVER_WORLD, new String[] {"Scene"}, "uSceneDepth", "uLowColor");

    protected final GpuBuffer scene = Gpu.uniforms("scene", 256);
    protected final GpuBuffer effect = Gpu.uniforms("effect", 512);
    private final Vector3d low;
    private final Vector3d high;
    private Gpu.Image small;
    private String detail = "";

    protected BoxEffect(Vector3d low, Vector3d high) {
        this.low = low;
        this.high = high;
    }

    /** The shader of a way of drawing, for a target of its own or for the world image. */
    protected record Shader(RenderPipeline small, RenderPipeline whole) {
        static Shader of(String name, String... samplers) {
            return new Shader(Gpu.pipeline(name, Gpu.REPLACE, BLOCKS, samplers), Gpu.pipeline(name, Gpu.OVER_WORLD, BLOCKS, samplers));
        }
    }

    protected abstract Shader shader(int method);
    /** 1 for always full size, 2 for half the size once the effect covers much of the view, 4 for always a quarter. */
    protected abstract int scale(int method);
    protected abstract void uniforms(Std140Builder data, int method, Frame frame);
    /** The samplers of the shader besides the depth. */
    protected abstract void bind(RenderPass pass, int method);
    /** What is drawn into textures of the effect's own before it is put on the view. */
    protected void bake(CommandEncoder encoder, int method, Frame frame) {}
    /** Draws a way that needs more than one fragment shader over the box. Returns false for the others. */
    protected boolean drawOwn(CommandEncoder encoder, int method, Frame frame, Plume.Rect rect) {
        return false;
    }
    /** Called once a frame before the timing begins, for work on the CPU. */
    protected void prepare(CommandEncoder encoder, int method, Frame frame) {}
    /** Called once a frame after everything is drawn. */
    protected void drawn(int method) {}

    @Override public void reset() {}
    @Override public String detail() { return detail; }

    @Override
    public void draw(int method, Frame frame, int repeats, GpuTimer timer) {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        int width = frame.world().width;
        int height = frame.world().height;
        Vector3d from = new Vector3d(low).sub(frame.camera());
        Vector3d to = new Vector3d(high).sub(frame.camera());
        Plume.Rect rect = Plume.project(frame.viewProjection(), from, to, width, height);
        if (rect == null) {
            detail = "out of view";
            timer.begin(encoder);
            timer.end(encoder);
            return;
        }
        int scale = scale(method);
        if (scale == 2 && rect.area() <= HALF_RESOLUTION_COVERAGE * width * height) scale = 1;
        int targetWidth = (width + scale - 1) / scale;
        int targetHeight = (height + scale - 1) / scale;
        if (scale > 1 && (small == null || small.width() != targetWidth || small.height() != targetHeight)) {
            if (small != null) small.close();
            small = Gpu.target("small effect", targetWidth, targetHeight);
        }
        double middleDistance = Math.max(1, Math.hypot((from.x + to.x) / 2, (from.z + to.z) / 2));
        int steps = Plume.steps(Math.max(rect.width(), rect.height()));
        int octaves = Plume.octaves(middleDistance, frame.projectionScaleY(), height);
        boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        Gpu.write(encoder, scene, data -> data.putMat4f(new Matrix4f(frame.viewProjection()).invert())
                .putVec4(targetWidth, targetHeight, SceneDepth.kind(), zeroToOne ? 1 : 0)
                .putVec4((float) from.x, (float) from.y, (float) from.z, 0)
                .putVec4((float) to.x, (float) to.y, (float) to.z, 0)
                .putVec4(frame.fogColor().x, frame.fogColor().y, frame.fogColor().z, 1)
                .putVec4(steps, octaves, (float) (frame.seconds() % 4096), method == 0 ? 0 : 1));
        Gpu.write(encoder, effect, data -> uniforms(data, method, frame));
        detail = scale == 1 ? "full resolution" : scale == 2 ? "half resolution" : "quarter resolution";

        prepare(encoder, method, frame);

        Shader shader = shader(method);
        boolean whole = scale == 1;
        timer.begin(encoder);
        for (int i = 0; i < repeats; i++) {
            bake(encoder, method, frame);
            if (drawOwn(encoder, method, frame, rect)) continue;
            Gpu.draw(encoder, whole ? shader.whole() : shader.small(), whole ? Gpu.WORLD : Gpu.SMOKE,
                    whole ? frame.world().getColorTextureView() : small.view(),
                    whole ? rect : rect.shrink(scale, targetWidth, targetHeight), pass -> {
                        pass.setUniform("Scene", scene);
                        pass.setUniform("Effect", effect);
                        pass.setUniform("uSceneDepth", SceneDepth.view(frame.world()), Gpu.nearest());
                        bind(pass, method);
                    });
            if (whole) continue;
            Gpu.draw(encoder, COMPOSITE, Gpu.WORLD, frame.world().getColorTextureView(), rect, pass -> {
                pass.setUniform("Scene", scene);
                pass.setUniform("uSceneDepth", SceneDepth.view(frame.world()), Gpu.nearest());
                pass.setUniform("uLowColor", small.view(), Gpu.linear());
            });
        }
        timer.end(encoder);
        drawn(method);
    }

    protected static void bindNoise(RenderPass pass) {
        pass.setUniform("uNoise", Gpu.noise().view(), Gpu.linear());
    }

    protected static float wrap(double value, double period) {
        return (float) (value - Math.floor(value / period) * period);
    }
}
