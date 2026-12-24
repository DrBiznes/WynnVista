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
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Random;

/** Draws the plume over the finished world image, by either method, through Minecraft's own graphics API. */
final class PlumeRenderer {
    /** As in WynnVista 2.3.0: a plume that covers more of the view than this is marched at half resolution. */
    private static final double HALF_RESOLUTION_COVERAGE = 0.12;
    /** A saved picture is made in this many tiles a side, one tile a frame. */
    private static final int TILES = 4;
    private static final int TILE_COUNT = TILES * TILES;
    /** Closer to the smoke than the first the saved picture is not used, beyond the second nothing else is. */
    private static final double PICTURE_FROM = 100;
    private static final double PICTURE_ONLY = 180;
    /** The camera moving further than this around a picture, in radians, has all of it made again at once. */
    private static final double STALE_ANGLE = 0.15;

    private static final int FRAME_SIZE = 64 + 8 * 16;
    private static final int COMPOSITE_SIZE = 16 + 2 * 64 + 2 * 16;

    private static final RenderPassLayout SMOKE = RenderPassLayout.simple("Plume Smoke", GpuFormat.RGBA16_FLOAT);
    private static final ColorTargetState REPLACE = new ColorTargetState(Optional.empty(), ColorTargetState.WRITE_ALL);
    private static final ColorTargetState OVER_WORLD =
            new ColorTargetState(Optional.of(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA), ColorTargetState.WRITE_COLOR);

    private static final RenderPipeline MARCH_VIEW = pipeline("march_view", OVER_WORLD, false, "uNoise", "uSceneDepth");
    private static final RenderPipeline MARCH_LOW = pipeline("march_view", REPLACE, false, "uNoise", "uSceneDepth");
    private static final RenderPipeline MARCH_PICTURE = pipeline("march_picture", REPLACE, false, "uNoise");
    private static final RenderPipeline COMPOSITE_LOW = pipeline("composite_low", OVER_WORLD, false, "uSceneDepth", "uLowColor");
    private static final RenderPipeline COMPOSITE_PICTURE = pipeline("composite_picture", OVER_WORLD, true, "uSceneDepth", "uOlder", "uNewer");
    private static final RenderPipeline COMPOSITE_BOTH = pipeline("composite_both", OVER_WORLD, true, "uSceneDepth", "uOlder", "uNewer", "uLowColor");

    private static RenderPipeline pipeline(String shader, ColorTargetState target, boolean saved, String... samplers) {
        BindGroupLayout.Builder bindings = BindGroupLayout.builder().withUniform("PlumeFrame", UniformType.UNIFORM_BUFFER);
        if (saved) bindings.withUniform("PlumeComposite", UniformType.UNIFORM_BUFFER);
        for (String sampler : samplers) bindings.withUniform(sampler, UniformType.COMBINED_IMAGE_SAMPLER);
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("plumetest", "pipeline/" + shader + (target == REPLACE ? "_smoke" : "")))
                .withVertexShader("core/screentriangle")
                .withFragmentShader(Identifier.fromNamespaceAndPath("plumetest", "core/" + shader))
                .withBindGroupLayout(bindings.build())
                .withColorTargetState(target)
                .withCull(false)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .build();
    }

    /** What one frame of the plume needs. The camera is relative to the vent. */
    record Frame(RenderTarget world, Matrix4f viewProjection, float projectionScaleY, Vector3d camera, double seconds, Vector4f fogColor) {}

    private static final class Picture {
        GpuTexture texture;
        GpuTextureView view;
        final Vector3d camera = new Vector3d();
        Matrix4f toClip = new Matrix4f();
        double seconds;
        boolean made;
    }

    private final GpuTexture noise;
    private final GpuTextureView noiseView;
    private final GpuBuffer viewFrame = uniforms("view", FRAME_SIZE);
    private final GpuBuffer pictureFrame = uniforms("picture", FRAME_SIZE);
    private final GpuBuffer pictureComposite = uniforms("picture composite", COMPOSITE_SIZE);
    private GpuTexture low;
    private GpuTextureView lowView;

    private Picture older = new Picture();
    private Picture newer = new Picture();
    private Picture making = new Picture();
    private int pictureSize;
    private int tile;

    /** How the last frame was drawn, for the results. */
    private String detail = "";
    private int drawnPixels;

    PlumeRenderer() {
        noise = createNoise();
        noiseView = RenderSystem.getDevice().createTextureView(noise);
    }

    String detail() { return detail; }
    /** Pixels of the view the plume's box covers. */
    int drawnPixels() { return drawnPixels; }

    /** Has the next picture start from nothing, as after a jump of the camera. */
    void forgetPictures() {
        older.made = newer.made = making.made = false;
        tile = 0;
    }

    /**
     * @param repeats how many times to do all of the GPU work, to make a small cost measurable; more than one
     *                draws the smoke too thickly
     * @param timer   told where the GPU work begins and ends
     */
    void draw(Method method, Frame frame, int repeats, GpuTimer timer) {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        int width = frame.world().width;
        int height = frame.world().height;
        Plume.Rect rect = method == Method.OFF ? null : Plume.project(frame.viewProjection(), frame.camera(), width, height);
        drawnPixels = rect == null ? 0 : (int) rect.area();
        detail = "";
        if (rect == null) {
            timer.begin(encoder);
            timer.end(encoder);
            return;
        }

        double clearance = Plume.clearance(frame.camera());
        float pictureShare = method == Method.TODAY ? 0
                : (float) Math.max(0, Math.min(1, (clearance - PICTURE_FROM) / (PICTURE_ONLY - PICTURE_FROM)));
        boolean march = pictureShare < 1;
        int scale = method != Method.TODAY ? 4 : rect.area() > HALF_RESOLUTION_COVERAGE * width * height ? 2 : 1;
        int targetWidth = (width + scale - 1) / scale;
        int targetHeight = (height + scale - 1) / scale;
        int firstTile = 0;
        int lastTile = 0;

        if (march && scale > 1) ensureLow(targetWidth, targetHeight);
        writeViewFrame(encoder, frame, rect, targetWidth, targetHeight, scale);
        if (pictureShare > 0) {
            ensurePictures(method.pictureSize());
            boolean all = !newer.made || angleBetween(newer.camera, frame.camera()) > STALE_ANGLE;
            if (all) {
                forgetPictures();
                begin(encoder, making, frame);
                lastTile = TILE_COUNT;
            } else {
                if (tile == 0) begin(encoder, making, frame);
                firstTile = tile;
                lastTile = tile + 1;
            }
            // Written before the tiles are drawn, so a picture that is finished this frame is shown from the next.
            Picture shown = all ? making : newer;
            if (all) writePictures(encoder, frame, pictureShare, shown, shown, 1);
            else writePictures(encoder, frame, pictureShare, older.made ? older : newer, newer, (float) (tile + 1) / TILE_COUNT);
            detail = method.pictureSize() + " px picture" + (march ? " + quarter resolution march" : "");
        } else {
            detail = scale == 1 ? "full resolution march" : scale == 2 ? "half resolution march" : "quarter resolution march";
        }

        boolean allTiles = lastTile == TILE_COUNT && firstTile == 0;
        timer.begin(encoder);
        for (int i = 0; i < repeats; i++) {
            if (march) {
                if (scale == 1) {
                    marchInto(encoder, frame, MARCH_VIEW, RenderPassLayouts.COLOR_ONLY, frame.world().getColorTextureView(), rect);
                } else {
                    marchInto(encoder, frame, MARCH_LOW, SMOKE, lowView, rect.shrink(scale, targetWidth, targetHeight));
                    if (pictureShare == 0) composite(encoder, frame, COMPOSITE_LOW, false, rect, Map.of("uLowColor", lowView));
                }
            }
            if (pictureShare > 0) {
                makeTiles(encoder, firstTile, lastTile);
                Picture from = allTiles ? making : older.made ? older : newer;
                Picture to = allTiles ? making : newer;
                if (march) composite(encoder, frame, COMPOSITE_BOTH, true, rect, Map.of("uOlder", from.view, "uNewer", to.view, "uLowColor", lowView));
                else composite(encoder, frame, COMPOSITE_PICTURE, true, rect, Map.of("uOlder", from.view, "uNewer", to.view));
            }
        }
        timer.end(encoder);

        if (pictureShare > 0) {
            tile = lastTile;
            if (tile == TILE_COUNT) {
                making.made = true;
                Picture free = older;
                older = newer;
                newer = making;
                making = free;
                making.made = false;
                tile = 0;
            }
        }
    }

    private static double angleBetween(Vector3d a, Vector3d b) {
        return new Vector3d(a).sub(Plume.MIDDLE).angle(new Vector3d(b).sub(Plume.MIDDLE));
    }

    private void begin(CommandEncoder encoder, Picture picture, Frame frame) {
        picture.camera.set(frame.camera());
        picture.seconds = frame.seconds();
        picture.toClip = Plume.frame(frame.camera());
        try (MemoryStack stack = MemoryStack.stackPush()) {
            Std140Builder data = Std140Builder.onStack(stack, FRAME_SIZE);
            putFrame(data, picture.toClip, pictureSize, pictureSize, picture.camera, picture.seconds,
                    Plume.steps(pictureSize), 4, frame.fogColor(), false);
            encoder.writeToBuffer(pictureFrame.slice(), data.get());
        }
    }

    private void writeViewFrame(CommandEncoder encoder, Frame frame, Plume.Rect rect, int targetWidth, int targetHeight, int scale) {
        double distance = Math.max(1, Math.sqrt(Math.pow(frame.camera().x, 2) + Math.pow(frame.camera().z, 2)));
        int steps = Plume.steps(Math.max(rect.width(), rect.height()));
        int octaves = Plume.octaves(distance * (scale == 4 ? 2 : 1), frame.projectionScaleY(), frame.world().height);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            Std140Builder data = Std140Builder.onStack(stack, FRAME_SIZE);
            putFrame(data, frame.viewProjection(), targetWidth, targetHeight, frame.camera(), frame.seconds(), steps, octaves, frame.fogColor(), true);
            encoder.writeToBuffer(viewFrame.slice(), data.get());
        }
    }

    /** The light is that of mid-morning in clear weather, so that every run is lit alike. */
    private static void putFrame(Std140Builder data, Matrix4f toClip, int width, int height, Vector3d camera, double seconds,
                                 int steps, int octaves, Vector4f fogColor, boolean stopAtTerrain) {
        boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        float sunLength = (float) Math.sqrt(0.5 + 0.5 + 0.0625);
        data.putMat4f(new Matrix4f(toClip).invert())
                .putVec4(width, height, 1, zeroToOne ? 1 : 0)
                .putVec4((float) -camera.x, (float) -camera.y, (float) -camera.z, 0.1f)
                .putVec4(Plume.HEIGHT, Plume.VENT_RADIUS, Plume.TOP_RADIUS, Plume.scroll(seconds))
                .putVec4(Plume.DRIFT_X, Plume.DRIFT_Z, steps, octaves)
                .putVec4(0.7071f / sunLength, 0.7071f / sunLength, 0.25f / sunLength, 0)
                .putVec4(0.92f, 0.90f, 0.86f, 0)
                .putVec4(0.5704f, 0.6014f, 0.682f, 0)
                .putVec4(fogColor.x, fogColor.y, fogColor.z, stopAtTerrain ? 1 : 0);
    }

    private void writePictures(CommandEncoder encoder, Frame frame, float share, Picture from, Picture to, float mix) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            Std140Builder data = Std140Builder.onStack(stack, COMPOSITE_SIZE);
            data.putVec4(share, mix, 0, 0)
                    .putMat4f(clip(from, frame.camera())).putMat4f(clip(to, frame.camera()))
                    .putVec4(plane(from, frame.camera())).putVec4(plane(to, frame.camera()));
            encoder.writeToBuffer(pictureComposite.slice(), data.get());
        }
    }

    private static Matrix4f clip(Picture picture, Vector3d camera) {
        return new Matrix4f(picture.toClip).translate((float) (camera.x - picture.camera.x),
                (float) (camera.y - picture.camera.y), (float) (camera.z - picture.camera.z));
    }

    private static Vector4f plane(Picture picture, Vector3d camera) {
        Vector3d normal = new Vector3d(Plume.MIDDLE).sub(picture.camera).normalize();
        double distance = new Vector3d(Plume.MIDDLE).sub(camera).dot(normal);
        return new Vector4f((float) normal.x, (float) normal.y, (float) normal.z, (float) distance);
    }

    private void marchInto(CommandEncoder encoder, Frame frame, RenderPipeline pipeline, RenderPassLayout layout,
                           GpuTextureView target, Plume.Rect rect) {
        try (RenderPass pass = encoder.createRenderPass(() -> "Plume march", layout, target, Optional.empty(), null,
                OptionalDouble.empty(), area(rect))) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            pass.setUniform("PlumeFrame", viewFrame);
            pass.setUniform("uNoise", noiseView, sampler(FilterMode.LINEAR));
            pass.setUniform("uSceneDepth", frame.world().getDepthTextureView(), sampler(FilterMode.NEAREST));
            drawIn(pass, rect);
        }
    }

    private void makeTiles(CommandEncoder encoder, int from, int to) {
        int side = pictureSize / TILES;
        Plume.Rect rect = to - from == TILE_COUNT ? new Plume.Rect(0, 0, pictureSize, pictureSize)
                : new Plume.Rect(from % TILES * side, from / TILES * side, (from % TILES + 1) * side, (from / TILES + 1) * side);
        try (RenderPass pass = encoder.createRenderPass(() -> "Plume picture", SMOKE, making.view, Optional.empty(), null,
                OptionalDouble.empty(), area(rect))) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(MARCH_PICTURE, pass.activeSubpass()));
            pass.setUniform("PlumeFrame", pictureFrame);
            pass.setUniform("uNoise", noiseView, sampler(FilterMode.LINEAR));
            drawIn(pass, rect);
        }
    }

    private void composite(CommandEncoder encoder, Frame frame, RenderPipeline pipeline, boolean saved, Plume.Rect rect,
                           Map<String, GpuTextureView> pictures) {
        try (RenderPass pass = encoder.createRenderPass(() -> "Plume composite", RenderPassLayouts.COLOR_ONLY,
                frame.world().getColorTextureView(), Optional.empty(), null, OptionalDouble.empty(), area(rect))) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            pass.setUniform("PlumeFrame", viewFrame);
            if (saved) pass.setUniform("PlumeComposite", pictureComposite);
            pass.setUniform("uSceneDepth", frame.world().getDepthTextureView(), sampler(FilterMode.NEAREST));
            pictures.forEach((name, view) -> pass.setUniform(name, view, sampler(FilterMode.LINEAR)));
            drawIn(pass, rect);
        }
    }

    /** A tile-based GPU, such as Apple's, loads and stores all of a pass's area, so it is kept to what is drawn. */
    private static RenderPass.RenderArea area(Plume.Rect rect) {
        return new RenderPass.RenderArea(rect.x0(), rect.y0(), rect.width(), rect.height());
    }

    private static void drawIn(RenderPass pass, Plume.Rect rect) {
        pass.enableScissor(rect.x0(), rect.y0(), rect.width(), rect.height());
        pass.draw(3, 1, 0, 0);
        pass.disableScissor();
    }

    private static GpuSampler sampler(FilterMode filter) {
        return RenderSystem.getSamplerCache().getClampToEdge(filter);
    }

    private static GpuBuffer uniforms(String name, int size) {
        return RenderSystem.getDevice().createBuffer(() -> "Plume " + name, GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, size);
    }

    private static GpuTexture smokeTexture(String name, int width, int height) {
        return RenderSystem.getDevice().createTexture("Plume " + name,
                GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING, GpuFormat.RGBA16_FLOAT, width, height, 1, 1);
    }

    private void ensureLow(int width, int height) {
        if (low != null && low.getWidth(0) == width && low.getHeight(0) == height) return;
        if (low != null) {
            lowView.close();
            low.close();
        }
        low = smokeTexture("low", width, height);
        lowView = RenderSystem.getDevice().createTextureView(low);
    }

    private void ensurePictures(int size) {
        if (pictureSize == size) return;
        pictureSize = size;
        for (Picture picture : new Picture[] {older, newer, making}) {
            if (picture.texture != null) {
                picture.view.close();
                picture.texture.close();
            }
            picture.texture = smokeTexture("picture", size, size);
            picture.view = RenderSystem.getDevice().createTextureView(picture.texture);
        }
        forgetPictures();
    }

    /** The noise of WynnVista 2.3.0, its 32 slices side by side with a border that wraps around. */
    private static GpuTexture createNoise() {
        byte[] values = new byte[32 * 32 * 32];
        new Random(0x57594E4EL).nextBytes(values);
        int width = 8 * 34;
        int height = 4 * 34;
        ByteBuffer pixels = MemoryUtil.memAlloc(width * height);
        for (int z = 0; z < 32; z++) {
            for (int y = 0; y < 34; y++) {
                for (int x = 0; x < 34; x++) {
                    int value = values[z * 1024 + (y + 31 & 31) * 32 + (x + 31 & 31)];
                    pixels.put((z / 8 * 34 + y) * width + z % 8 * 34 + x, (byte) value);
                }
            }
        }
        GpuDevice device = RenderSystem.getDevice();
        GpuTexture texture = device.createTexture("Plume noise", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.R8_UNORM, width, height, 1, 1);
        device.createCommandEncoder().writeToTexture(texture, pixels, 0, 0, 0, 0, width, height);
        MemoryUtil.memFree(pixels);
        return texture;
    }
}
