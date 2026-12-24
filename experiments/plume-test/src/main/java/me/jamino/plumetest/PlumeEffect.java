package me.jamino.plumetest;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;

import java.util.List;

/** The smoke plume: marched for each pixel, or as a saved picture that is made anew a tile a frame. */
final class PlumeEffect implements TestEffect {
    private static final int TODAY = 0;
    private static final int LEAN = 2;

    /** As in WynnVista 2.3.0: a plume that covers more of the view than this is marched at half resolution. */
    private static final double HALF_RESOLUTION_COVERAGE = 0.12;
    private static final int PICTURE_SIZE = 512;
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
    private static final String[] FRAME = {"PlumeFrame"};
    private static final String[] FRAME_AND_PICTURES = {"PlumeFrame", "PlumeComposite"};

    private static final RenderPipeline MARCH_VIEW = Gpu.pipeline("march_view", Gpu.OVER_WORLD, FRAME, "uNoise", "uSceneDepth");
    private static final RenderPipeline MARCH_LOW = Gpu.pipeline("march_view", Gpu.REPLACE, FRAME, "uNoise", "uSceneDepth");
    private static final RenderPipeline MARCH_PICTURE = Gpu.pipeline("march_picture", Gpu.REPLACE, FRAME, "uNoise");
    private static final RenderPipeline MARCH_LOW_LEAN = Gpu.pipeline("march_view_lean", Gpu.REPLACE, FRAME, "uNoise", "uSceneDepth");
    private static final RenderPipeline MARCH_PICTURE_LEAN = Gpu.pipeline("march_picture_lean", Gpu.REPLACE, FRAME, "uNoise");
    private static final RenderPipeline COMPOSITE_LOW = Gpu.pipeline("composite_low", Gpu.OVER_WORLD, FRAME, "uSceneDepth", "uLowColor");
    private static final RenderPipeline COMPOSITE_PICTURE =
            Gpu.pipeline("composite_picture", Gpu.OVER_WORLD, FRAME_AND_PICTURES, "uSceneDepth", "uOlder", "uNewer");
    private static final RenderPipeline COMPOSITE_BOTH =
            Gpu.pipeline("composite_both", Gpu.OVER_WORLD, FRAME_AND_PICTURES, "uSceneDepth", "uOlder", "uNewer", "uLowColor");

    private static final class Picture {
        final Gpu.Image image = Gpu.target("plume picture", PICTURE_SIZE, PICTURE_SIZE);
        final Vector3d camera = new Vector3d();
        Matrix4f toClip = new Matrix4f();
        boolean made;
    }

    private final GpuBuffer viewFrame = Gpu.uniforms("plume view", FRAME_SIZE);
    private final GpuBuffer pictureFrame = Gpu.uniforms("plume picture", FRAME_SIZE);
    private final GpuBuffer pictures = Gpu.uniforms("plume composite", COMPOSITE_SIZE);
    private Gpu.Image low;
    private Picture older = new Picture();
    private Picture newer = new Picture();
    private Picture making = new Picture();
    private int tile;
    private String detail = "";

    @Override public String name() { return "plume"; }
    @Override public List<String> methods() { return List.of("today", "saved picture", "saved picture, lean"); }
    @Override public double lift() { return 90; }
    @Override public String detail() { return detail; }

    @Override
    public List<View> views() {
        return List.of(at("1200 blocks", 1200, 0), at("565 blocks", 565, 0), at("565 blocks, flying past", 565, 30),
                at("160 blocks", 160, 0), at("65 blocks", 65, 0));
    }

    /** Past the smoke and towards it, through the distances at which the picture gives way to the march. */
    @Override
    public View flight() {
        return new View("flight", new Vector3d(-60, 60, -420), Plume.MIDDLE, new Vector3d(10, 4, 38));
    }

    private static View at(String name, double distance, double speed) {
        return new View(name, new Vector3d(0, 20, -distance), Plume.MIDDLE, new Vector3d(speed, 0, 0));
    }

    @Override
    public void reset() {
        older.made = newer.made = making.made = false;
        tile = 0;
    }

    @Override
    public void draw(int method, Frame frame, int repeats, GpuTimer timer) {
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        int width = frame.world().width;
        int height = frame.world().height;
        Plume.Rect rect = Plume.project(frame.viewProjection(), frame.camera(), width, height);
        if (rect == null) {
            detail = "out of view";
            timer.begin(encoder);
            timer.end(encoder);
            return;
        }

        double clearance = Plume.clearance(frame.camera());
        float pictureShare = method == TODAY ? 0
                : (float) Math.max(0, Math.min(1, (clearance - PICTURE_FROM) / (PICTURE_ONLY - PICTURE_FROM)));
        boolean march = pictureShare < 1;
        int scale = method != TODAY ? 4 : rect.area() > HALF_RESOLUTION_COVERAGE * width * height ? 2 : 1;
        int targetWidth = (width + scale - 1) / scale;
        int targetHeight = (height + scale - 1) / scale;
        if (march && scale > 1 && (low == null || low.width() != targetWidth || low.height() != targetHeight)) {
            if (low != null) low.close();
            low = Gpu.target("plume low", targetWidth, targetHeight);
        }

        writeViewFrame(encoder, frame, rect, targetWidth, targetHeight, scale, method == LEAN);
        detail = scale == 1 ? "full resolution march" : scale == 2 ? "half resolution march" : "quarter resolution march";
        int firstTile = 0;
        int lastTile = 0;
        if (pictureShare > 0) {
            boolean all = !newer.made || angleBetween(newer.camera, frame.camera()) > STALE_ANGLE;
            if (all) reset();
            if (tile == 0) begin(encoder, making, frame);
            firstTile = tile;
            lastTile = all ? TILE_COUNT : tile + 1;
            if (all) writePictures(encoder, frame, pictureShare, making, making, 1);
            else writePictures(encoder, frame, pictureShare, older.made ? older : newer, newer, (float) (tile + 1) / TILE_COUNT);
            detail = march ? "picture + " + detail : "picture";
        }

        boolean allTiles = lastTile - firstTile == TILE_COUNT;
        Picture from = allTiles ? making : older.made ? older : newer;
        Picture to = allTiles ? making : newer;
        timer.begin(encoder);
        for (int i = 0; i < repeats; i++) {
            if (march && scale == 1) {
                Gpu.draw(encoder, MARCH_VIEW, Gpu.WORLD, frame.world().getColorTextureView(), rect, pass -> bindMarch(pass, frame));
            } else if (march) {
                Gpu.draw(encoder, method == LEAN ? MARCH_LOW_LEAN : MARCH_LOW, Gpu.SMOKE, low.view(), rect.shrink(scale, targetWidth, targetHeight),
                        pass -> bindMarch(pass, frame));
            }
            if (pictureShare > 0) makeTiles(encoder, method == LEAN ? MARCH_PICTURE_LEAN : MARCH_PICTURE, firstTile, lastTile);
            if (pictureShare == 0 && scale == 1) continue;
            RenderPipeline composite = pictureShare == 0 ? COMPOSITE_LOW : march ? COMPOSITE_BOTH : COMPOSITE_PICTURE;
            boolean saved = pictureShare > 0;
            Gpu.draw(encoder, composite, Gpu.WORLD, frame.world().getColorTextureView(), rect, pass -> {
                pass.setUniform("PlumeFrame", viewFrame);
                pass.setUniform("uSceneDepth", SceneDepth.view(frame.world()), Gpu.nearest());
                if (march) pass.setUniform("uLowColor", low.view(), Gpu.linear());
                if (!saved) return;
                pass.setUniform("PlumeComposite", pictures);
                pass.setUniform("uOlder", from.image.view(), Gpu.linear());
                pass.setUniform("uNewer", to.image.view(), Gpu.linear());
            });
        }
        timer.end(encoder);

        if (pictureShare == 0) return;
        tile = lastTile;
        if (tile < TILE_COUNT) return;
        Picture free = older;
        older = newer;
        newer = making;
        newer.made = true;
        making = free;
        making.made = false;
        tile = 0;
    }

    private void bindMarch(RenderPass pass, Frame frame) {
        pass.setUniform("PlumeFrame", viewFrame);
        pass.setUniform("uNoise", Gpu.noise().view(), Gpu.linear());
        pass.setUniform("uSceneDepth", SceneDepth.view(frame.world()), Gpu.nearest());
    }

    private void makeTiles(CommandEncoder encoder, RenderPipeline march, int from, int to) {
        int side = PICTURE_SIZE / TILES;
        Plume.Rect rect = to - from == TILE_COUNT ? new Plume.Rect(0, 0, PICTURE_SIZE, PICTURE_SIZE)
                : new Plume.Rect(from % TILES * side, from / TILES * side, (from % TILES + 1) * side, (from / TILES + 1) * side);
        Gpu.draw(encoder, march, Gpu.SMOKE, making.image.view(), rect, pass -> {
            pass.setUniform("PlumeFrame", pictureFrame);
            pass.setUniform("uNoise", Gpu.noise().view(), Gpu.linear());
        });
    }

    private static double angleBetween(Vector3d a, Vector3d b) {
        return new Vector3d(a).sub(Plume.MIDDLE).angle(new Vector3d(b).sub(Plume.MIDDLE));
    }

    private void begin(CommandEncoder encoder, Picture picture, Frame frame) {
        picture.camera.set(frame.camera());
        picture.toClip = Plume.frame(frame.camera());
        writeFrame(encoder, pictureFrame, picture.toClip, PICTURE_SIZE, PICTURE_SIZE, frame, Plume.steps(PICTURE_SIZE), 4, false, false);
    }

    private void writeViewFrame(CommandEncoder encoder, Frame frame, Plume.Rect rect, int targetWidth, int targetHeight, int scale, boolean lean) {
        double distance = Math.max(1, Math.hypot(frame.camera().x, frame.camera().z));
        int steps = Plume.steps(Math.max(rect.width(), rect.height()));
        int octaves = Plume.octaves(distance * (scale == 4 ? 2 : 1), frame.projectionScaleY(), frame.world().height);
        writeFrame(encoder, viewFrame, frame.viewProjection(), targetWidth, targetHeight, frame, lean ? Math.min(steps, 36) : steps, octaves, lean, true);
    }

    /** The light is that of mid-morning in clear weather, so that every run is lit alike. */
    private static void writeFrame(CommandEncoder encoder, GpuBuffer buffer, Matrix4f toClip, int width, int height, Frame frame,
                                   int steps, int octaves, boolean smooth, boolean stopAtTerrain) {
        boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
        Vector3d camera = frame.camera();
        Gpu.write(encoder, buffer, data -> data.putMat4f(new Matrix4f(toClip).invert())
                .putVec4(width, height, SceneDepth.kind(), zeroToOne ? 1 : 0)
                .putVec4((float) -camera.x, (float) -camera.y, (float) -camera.z, 0.1f)
                .putVec4(Plume.HEIGHT, Plume.VENT_RADIUS, Plume.TOP_RADIUS, Plume.scroll(frame.seconds()))
                .putVec4(Plume.DRIFT_X, Plume.DRIFT_Z, steps, octaves)
                .putVec4(Light.X, Light.Y, Light.Z, smooth ? 1 : 0)
                .putVec4(Light.RED, Light.GREEN, Light.BLUE, 0)
                .putVec4(Light.SKY_RED, Light.SKY_GREEN, Light.SKY_BLUE, 0)
                .putVec4(frame.fogColor().x, frame.fogColor().y, frame.fogColor().z, stopAtTerrain ? 1 : 0));
    }

    private void writePictures(CommandEncoder encoder, Frame frame, float share, Picture from, Picture to, float mix) {
        Gpu.write(encoder, pictures, data -> data.putVec4(share, mix, 0, 0)
                .putMat4f(clip(from, frame.camera())).putMat4f(clip(to, frame.camera()))
                .putVec4(plane(from, frame.camera())).putVec4(plane(to, frame.camera())));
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
}
