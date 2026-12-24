package me.jamino.plumetest;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.fabricmc.loader.api.FabricLoader;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.util.List;

/**
 * Where the terrain is that effects stop at: Minecraft's depth, or with Distant Horizons a texture of the distance in
 * blocks to its terrain and Minecraft's, made once a frame for all effects.
 */
final class SceneDepth {
    static final boolean DISTANT_HORIZONS = FabricLoader.getInstance().isModLoaded("distanthorizons");
    private static final RenderPassLayout LAYOUT = RenderPassLayout.simple("Distance", GpuFormat.R32_FLOAT);
    private static final RenderPipeline PASS =
            Gpu.pipeline("scene_distance", Gpu.REPLACE, new String[] {"Both"}, "uNearDepth", "uFarDepth");

    private static GpuBuffer both;
    private static Gpu.Image distance;
    private static GpuTextureView far;

    private SceneDepth() {}

    static void register() {
        if (DISTANT_HORIZONS) DistantHorizonsDepth.register();
    }

    /** Called once a frame, before any effect. */
    static void update(RenderTarget world, Matrix4f viewProjection) {
        far = DISTANT_HORIZONS ? DistantHorizonsDepth.take() : null;
        if (far == null) return;
        if (both == null) both = Gpu.uniforms("both depths", 144);
        if (distance == null || distance.width() != world.width || distance.height() != world.height) {
            if (distance != null) distance.close();
            distance = Gpu.target("scene distance", world.width, world.height, GpuFormat.R32_FLOAT);
        }
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        Gpu.write(encoder, both, data -> data.putMat4f(new Matrix4f(viewProjection).invert())
                .putMat4f(DistantHorizonsDepth.inverse())
                .putVec4(world.width, world.height, RenderSystem.getDevice().getDeviceInfo().isZZeroToOne() ? 1 : 0, 0));
        merge(encoder, world);
    }

    private static void merge(CommandEncoder encoder, RenderTarget world) {
        Gpu.draw(encoder, PASS, LAYOUT, distance.view(), new Plume.Rect(0, 0, world.width, world.height), pass -> {
            pass.setUniform("Both", both);
            pass.setUniform("uNearDepth", world.getDepthTextureView(), Gpu.nearest());
            pass.setUniform("uFarDepth", far, Gpu.nearest());
        });
    }

    static GpuTextureView view(RenderTarget world) {
        return far != null ? distance.view() : world.getDepthTextureView();
    }

    /** For a pass that draws against Minecraft's depth, which it can't read as well: the distances, or without them anything. */
    static GpuTextureView beside() {
        return far != null ? distance.view() : Gpu.noise().view();
    }

    /** What {@code uTarget.z} tells the shaders: 2 when the texture holds distances, 1 when it holds a depth that is 0 at the far plane. */
    static float kind() {
        return far != null ? 2 : 1;
    }

    /** Stands in for an effect to time the making of the texture. */
    static final class Cost implements TestEffect {
        @Override public String name() { return "distant-horizons-depth"; }
        @Override public List<String> methods() { return List.of("both depths into one"); }
        @Override public List<View> views() { return List.of(new View("over the ground", new Vector3d(0, 40, 0), new Vector3d(0, 20, 200))); }
        @Override public double lift() { return 90; }
        @Override public void reset() {}
        @Override public String detail() { return far != null ? "full resolution" : "not drawn by Distant Horizons"; }

        @Override
        public void draw(int method, Frame frame, int repeats, GpuTimer timer) {
            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
            timer.begin(encoder);
            for (int i = 0; i < repeats && far != null; i++) merge(encoder, frame.world());
            timer.end(encoder);
        }
    }
}
