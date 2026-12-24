package me.jamino.plumetest;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import org.joml.Vector3d;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.function.Consumer;

/** The mist of the Mistwoods: marched through its noise, or through a map of its surface that is worked out once a frame. */
final class MistEffect extends BoxEffect {
    private static final int WEST = -1728;
    private static final int NORTH = -1040;
    private static final int WIDTH = 816;
    private static final int LENGTH = 576;
    private static final int SKIRT = 56;
    private static final int TEXEL = 2;
    private static final double PERIOD = 2048;
    /** Seconds in which the noise drifts through whole repeats. */
    private static final double CYCLE = 6400;

    private final Shader today = Shader.of("today/mistwoods_mist", "uSceneDepth", "uNoise", "uTerrainMap");
    private final Shader view = Shader.of("mist_view", "uSceneDepth", "uSurface", "uLight", "uDetail");
    private final RenderPipeline surfacePass = Gpu.pipeline("mist_surface", Gpu.REPLACE, new String[] {"Effect"}, "uNoise", "uTerrainMap");
    private final RenderPipeline lightPass = Gpu.pipeline("mist_light", Gpu.REPLACE, new String[] {"Effect"}, "uSurface");
    private final Gpu.Image terrain = terrainMap();
    private final Gpu.Image detail = Noise.detailImage();
    private final Gpu.Image surface = Gpu.target("mist surface", WIDTH / TEXEL, (LENGTH + SKIRT) / TEXEL);
    private final Gpu.Image light = Gpu.target("mist light", WIDTH / TEXEL, (LENGTH + SKIRT) / TEXEL);

    MistEffect() {
        super(new Vector3d(WEST, 28, NORTH), new Vector3d(WEST + WIDTH, 189, NORTH + LENGTH + SKIRT));
    }

    @Override public String name() { return "mist"; }
    @Override public List<String> methods() { return List.of("today", "surface map, half", "surface map, quarter"); }
    /** The ground of the woods is at about y 50 to 60. */
    @Override public double lift() { return 18; }

    @Override
    public List<View> views() {
        return List.of(new View("from outside, above", new Vector3d(-1300, 260, 20), new Vector3d(-1350, 130, -700)),
                new View("above the woods, flying", new Vector3d(-1500, 215, -500), new Vector3d(-1300, 140, -800), new Vector3d(18, 0, -24)),
                new View("skimming the top", new Vector3d(-1480, 172, -560), new Vector3d(-1300, 160, -800)),
                new View("mistfall over the wall", new Vector3d(-1360, 125, -985), new Vector3d(-1360, 100, -850)));
    }

    @Override protected Shader shader(int method) { return method == 0 ? today : view; }
    @Override protected int scale(int method) { return method == 2 ? 4 : 2; }

    @Override
    protected void uniforms(Std140Builder data, int method, Frame frame) {
        Vector3d camera = frame.camera();
        data.putVec4((float) (WEST - camera.x), (float) (NORTH - camera.z), WIDTH, LENGTH)
                .putFloat((float) camera.y)
                .putVec2(wrap(camera.x, PERIOD), wrap(camera.z, PERIOD))
                .putFloat((float) (frame.seconds() / CYCLE % 1))
                .putVec3(Light.X, Light.Y, Light.Z).putVec3(Light.RED, Light.GREEN, Light.BLUE)
                .putVec3(Light.SKY_RED, Light.SKY_GREEN, Light.SKY_BLUE)
                .putFloat(Light.GLOW).putFloat(0);
    }

    @Override
    protected void bake(CommandEncoder encoder, int method, Frame frame) {
        if (method == 0) return;
        pass(encoder, surfacePass, surface, pass -> {
            bindNoise(pass);
            pass.setUniform("uTerrainMap", terrain.view(), Gpu.linear());
        });
        pass(encoder, lightPass, light, pass -> pass.setUniform("uSurface", surface.view(), Gpu.linear()));
    }

    private void pass(CommandEncoder encoder, RenderPipeline pipeline, Gpu.Image target, Consumer<RenderPass> bind) {
        Gpu.draw(encoder, pipeline, Gpu.SMOKE, target.view(), new Plume.Rect(0, 0, target.width(), target.height()), pass -> {
            pass.setUniform("Effect", effect);
            bind.accept(pass);
        });
    }

    @Override
    protected void bind(RenderPass pass, int method) {
        if (method == 0) {
            bindNoise(pass);
            pass.setUniform("uTerrainMap", terrain.view(), Gpu.linear());
        } else {
            pass.setUniform("uSurface", surface.view(), Gpu.linear());
            pass.setUniform("uLight", light.view(), Gpu.linear());
            pass.setUniform("uDetail", detail.view(), Gpu.repeating());
        }
    }

    private static Gpu.Image terrainMap() {
        try (InputStream file = MistEffect.class.getResourceAsStream("/assets/plumetest/maps/mistwoods.png");
             NativeImage image = NativeImage.read(file)) {
            int width = image.getWidth();
            int height = image.getHeight();
            byte[] bytes = new byte[width * height * 4];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = image.getPixel(x, y);
                    int at = (y * width + x) * 4;
                    bytes[at] = (byte) (argb >> 16);
                    bytes[at + 1] = (byte) (argb >> 8);
                    bytes[at + 2] = (byte) argb;
                    bytes[at + 3] = (byte) (argb >> 24);
                }
            }
            return Gpu.upload("mist terrain", GpuFormat.RGBA8_UNORM, width, height, bytes);
        } catch (IOException e) {
            throw new IllegalStateException("The map of the Mistwoods could not be read", e);
        }
    }
}
