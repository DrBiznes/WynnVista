package me.jamino.plumetest;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Random;
import java.util.function.Consumer;

/** The few things every effect of the test does with Minecraft's graphics API. */
final class Gpu {
    static final ColorTargetState REPLACE = new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_ALL);
    static final ColorTargetState OVER_WORLD =
            new ColorTargetState(Optional.of(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA), ColorTargetState.WRITE_COLOR);
    static final RenderPassLayout SMOKE = RenderPassLayout.simple("Effect", GpuFormat.RGBA16_FLOAT);
    static final RenderPassLayout WORLD = RenderPassLayouts.COLOR_ONLY;

    private static Image noise;

    private Gpu() {}

    /** A texture and its view. */
    record Image(GpuTexture texture, GpuTextureView view) {
        int width() { return texture.getWidth(0); }
        int height() { return texture.getHeight(0); }

        void close() {
            view.close();
            texture.close();
        }
    }

    /** Draws a fragment shader over a rectangle. */
    static RenderPipeline pipeline(String shader, ColorTargetState target, String[] blocks, String... samplers) {
        BindGroupLayout.Builder bindings = BindGroupLayout.builder();
        for (String block : blocks) bindings.withUniform(block, UniformType.UNIFORM_BUFFER);
        for (String sampler : samplers) bindings.withUniform(sampler, UniformType.COMBINED_IMAGE_SAMPLER);
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("plumetest", "pipeline/" + shader + (target == REPLACE ? "_off_screen" : "")))
                .withVertexShader("core/screentriangle")
                .withFragmentShader(Identifier.fromNamespaceAndPath("plumetest", "core/" + shader))
                .withBindGroupLayout(bindings.build())
                .withColorTargetState(target)
                .withCull(false)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .build();
    }

    /** Draws a mesh whose vertex shader works out its own vertices, against the depth of the world. */
    static RenderPipeline mesh(String shader, ColorTargetState target, String[] blocks, String... samplers) {
        BindGroupLayout.Builder bindings = BindGroupLayout.builder();
        for (String block : blocks) bindings.withUniform(block, UniformType.UNIFORM_BUFFER);
        for (String sampler : samplers) bindings.withUniform(sampler, UniformType.COMBINED_IMAGE_SAMPLER);
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("plumetest", "pipeline/" + shader))
                .withVertexShader(Identifier.fromNamespaceAndPath("plumetest", "core/" + shader))
                .withFragmentShader(Identifier.fromNamespaceAndPath("plumetest", "core/" + shader))
                .withBindGroupLayout(bindings.build())
                .withColorTargetState(target)
                .withDepthStencilState(DepthStencilState.DEFAULT)
                .withCull(false)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .build();
    }

    /** {@code vertices} vertices of a {@link #mesh} on the world, which hides it and is hidden by it. */
    static void drawMesh(CommandEncoder encoder, RenderPipeline pipeline, RenderTarget world, Plume.Rect rect, int vertices,
                         Consumer<RenderPass> bind) {
        drawMeshes(encoder, pipeline, RenderPassLayouts.COLOR_DEPTH, world.getColorTextureView(), world.getDepthTextureView(), false,
                rect, List.of(new int[] {0, vertices, 0}), bind);
    }

    /** Parts of a {@link #mesh}, each its first vertex, how many there are and its instance, into images that are cleared first. */
    static void drawMeshes(CommandEncoder encoder, RenderPipeline pipeline, RenderPassLayout layout, GpuTextureView colour,
                           GpuTextureView depth, Plume.Rect rect, List<int[]> draws, Consumer<RenderPass> bind) {
        drawMeshes(encoder, pipeline, layout, colour, depth, true, rect, draws, bind);
    }

    private static void drawMeshes(CommandEncoder encoder, RenderPipeline pipeline, RenderPassLayout layout, GpuTextureView colour,
                                   GpuTextureView depth, boolean clear, Plume.Rect rect, List<int[]> draws, Consumer<RenderPass> bind) {
        RenderPass.RenderArea area = new RenderPass.RenderArea(rect.x0(), rect.y0(), rect.width(), rect.height());
        try (RenderPass pass = encoder.createRenderPass(() -> pipeline.getLocation().toString(), layout, colour,
                clear ? Optional.of(new Vector4f(0, 0, 0, 0)) : Optional.empty(), depth, clear ? OptionalDouble.of(0) : OptionalDouble.empty(), area)) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            bind.accept(pass);
            pass.enableScissor(rect.x0(), rect.y0(), rect.width(), rect.height());
            for (int[] draw : draws) {
                if (draw[1] > 0) pass.draw(draw[1], 1, draw[0], draw[2]);
            }
            pass.disableScissor();
        }
    }

    /** One draw over {@code rect}; {@code bind} sets the uniforms. */
    static void draw(CommandEncoder encoder, RenderPipeline pipeline, RenderPassLayout layout, GpuTextureView target,
                     Plume.Rect rect, Consumer<RenderPass> bind) {
        // A tile-based GPU, such as Apple's, loads and stores all of a pass's area, so it is kept to what is drawn.
        RenderPass.RenderArea area = new RenderPass.RenderArea(rect.x0(), rect.y0(), rect.width(), rect.height());
        try (RenderPass pass = encoder.createRenderPass(() -> pipeline.getLocation().toString(), layout, target, Optional.empty(),
                null, OptionalDouble.empty(), area)) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            bind.accept(pass);
            pass.enableScissor(rect.x0(), rect.y0(), rect.width(), rect.height());
            pass.draw(3, 1, 0, 0);
            pass.disableScissor();
        }
    }

    static GpuSampler linear() {
        return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
    }

    static GpuSampler nearest() {
        return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
    }

    static GpuSampler repeating() {
        return RenderSystem.getSamplerCache().getSampler(AddressMode.REPEAT,
                AddressMode.REPEAT, FilterMode.LINEAR, FilterMode.LINEAR, true);
    }

    static GpuBuffer uniforms(String name, int size) {
        return RenderSystem.getDevice().createBuffer(() -> "Plume test " + name, GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, size);
    }

    /** Fills a uniform buffer, before the passes that read it. */
    static void write(CommandEncoder encoder, GpuBuffer buffer, Consumer<Std140Builder> fields) {
        ByteBuffer bytes = MemoryUtil.memCalloc((int) buffer.size());
        try {
            fields.accept(Std140Builder.intoBuffer(bytes));
            bytes.clear();
            encoder.writeToBuffer(buffer.slice(), bytes);
        } finally {
            MemoryUtil.memFree(bytes);
        }
    }

    /** Something effects draw into and read from. */
    static Image target(String name, int width, int height) {
        return target(name, width, height, GpuFormat.RGBA16_FLOAT);
    }

    static Image target(String name, int width, int height, GpuFormat format) {
        return image(name, GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING, format, width, height, 1);
    }

    private static Image image(String name, int usage, GpuFormat format, int width, int height, int levels) {
        GpuDevice device = RenderSystem.getDevice();
        GpuTexture texture = device.createTexture("Plume test " + name, usage, format, width, height, 1, levels);
        return new Image(texture, device.createTextureView(texture));
    }

    /** A texture from its bytes, level by level. */
    static Image upload(String name, GpuFormat format, int width, int height, byte[]... levels) {
        Image image = image(name, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, format, width, height, levels.length);
        for (int level = 0; level < levels.length; level++) {
            ByteBuffer pixels = MemoryUtil.memAlloc(levels[level].length);
            pixels.put(levels[level]).flip();
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(image.texture(), pixels, level, 0, 0, 0,
                    width >> level, height >> level);
            MemoryUtil.memFree(pixels);
        }
        return image;
    }

    /** A texture without smaller levels that the CPU fills again and again. */
    static Image list(String name, GpuFormat format, int width, int height) {
        return image(name, GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING, format, width, height, 1);
    }

    /** Fills the first rows of a {@link #list}. */
    static void fill(CommandEncoder encoder, Image image, byte[] pixels, int rows) {
        ByteBuffer bytes = MemoryUtil.memAlloc(rows * image.width() * image.texture().getFormat().blockSize());
        bytes.put(pixels, 0, bytes.capacity()).flip();
        encoder.writeToTexture(image.texture(), bytes, 0, 0, 0, 0, image.width(), rows);
        MemoryUtil.memFree(bytes);
    }

    static byte[] noiseValues() {
        byte[] values = new byte[32 * 32 * 32];
        new Random(0x57594E4EL).nextBytes(values);
        return values;
    }

    /** The noise of WynnVista 2.3.0, its 32 slices side by side with a border that wraps around. */
    static Image noise() {
        if (noise != null) return noise;
        byte[] values = noiseValues();
        int width = 8 * 34;
        int height = 4 * 34;
        byte[] pixels = new byte[width * height];
        for (int z = 0; z < 32; z++) {
            for (int y = 0; y < 34; y++) {
                for (int x = 0; x < 34; x++) {
                    pixels[(z / 8 * 34 + y) * width + z % 8 * 34 + x] = values[z * 1024 + (y + 31 & 31) * 32 + (x + 31 & 31)];
                }
            }
        }
        noise = upload("noise", GpuFormat.R8_UNORM, width, height, pixels);
        return noise;
    }
}
