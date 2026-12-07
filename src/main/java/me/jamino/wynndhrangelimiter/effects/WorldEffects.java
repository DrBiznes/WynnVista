package me.jamino.wynndhrangelimiter.effects;

import me.jamino.wynndhrangelimiter.debug.FixtureBurst;
import me.jamino.wynndhrangelimiter.ModConfig;
import me.jamino.wynndhrangelimiter.WynnVistaMod;
import me.jamino.wynndhrangelimiter.compat.iris.IrisSupport;
import me.jamino.wynndhrangelimiter.visibility.VisibilitySnapshot;
import me.jamino.wynndhrangelimiter.visibility.WorldContextResolver;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.mojang.renderpearl.backend.opengl.FrameBufferAttachment;
import com.mojang.blaze3d.pipeline.RenderTarget;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Draws WynnVista's world effects over the finished world image, before the hand and HUD. Effects are
 * ray-marched in a view-covering pass that reads the vanilla depth buffer and, when a LOD mod is rendering,
 * that mod's depth through {@link LodDepth}; they therefore work at any distance, with or without LODs.
 *
 * <p>The effects are those registered in {@link EffectAreas}. Each is independent: it has its own config switch
 * and program, is hidden with the LOD region mask, is skipped when outside the view, and only shades its own
 * screen rectangle.
 */
public final class WorldEffects {
    private static final Logger LOGGER = LoggerFactory.getLogger("wynnvista-effects");
    private static final int NOISE_SIZE = 32;
    private static final String TEXTURES = "/assets/wynnvista/textures/effects/";
    /** Share of the view an effect must cover before it is marched at half resolution. */
    private static final double HALF_RESOLUTION_COVERAGE = 0.12;
    /** Blocks after which the ripples on water repeat: the noise texture's size times RIPPLE_SIZE in scene.glsl. */
    private static final double RIPPLE_PERIOD = NOISE_SIZE * 6.0;
    /** Ticks after which they repeat in time: the same size, at half a noise cell per second. */
    private static final long RIPPLE_TICKS = NOISE_SIZE * 2 * 20;

    private static boolean failed;
    private static boolean created;
    private static int vertexArray;
    private static int framebuffer;
    private static int sampler;
    private static int noiseTexture;
    private static int fogTable;
    private static EffectProgram packCloudProgram;
    private static boolean packCloudsBroken;
    private static PackClouds.Kind wantedPackClouds;
    private static int packCloudFramebuffer;
    private static int packCloudTexture;
    private static final int PACK_CLOUD_MARGIN = 3;
    private static int packCloudWidth;
    private static int packCloudHeight;
    private static EffectFog.PackOptions waterPack;
    private static PackWater packWater;
    private static FogModel tableModel;
    private static FogModel.Env tableEnv;
    private static FogTable.Range tableRange;
    private static EffectProgram upsample;
    private static int lowFramebuffer;
    private static int lowColor;
    private static int lowDistance;
    private static int lowSizeX;
    private static int lowSizeY;
    /** The stencil of the effects' framebuffer, in which the upsample takes down the pixels it covers. */
    private static int coverStencil;
    private static int coverWidth;
    private static int coverHeight;
    private static boolean coverBroken;
    /** For the profile: the pixels the last second pass of a half-resolution effect marched. */
    private static int secondPassPixels = -1;
    private static int secondPassQuery;
    /** A copy of the world image under the effect about to be drawn, for its edge pixels ({@link #copyBehind}). */
    private static int behindFramebuffer;
    private static int behindTexture;
    private static int behindWidth;
    private static int behindHeight;
    private static int behindFormat;
    /**
     * Internal format of the buffer in which a shader pack keeps the distance to its scene resolved over
     * frames ({@link FogModel#resolvedDistanceBuffer}): one 16-bit channel.
     */
    static final int RESOLVED_DISTANCE_FORMAT = GL30C.GL_R16;
    /**
     * Size and internal format of the buffer in which a shader pack keeps its light card
     * ({@link FogModel#lightCardBuffer}).
     */
    static final int LIGHT_CARD_WIDTH = 32;
    static final int LIGHT_CARD_HEIGHT = 16;
    static final int LIGHT_CARD_FORMAT = GL11C.GL_RGBA16;
    private static final Map<String, EffectProgram> PROGRAMS = new HashMap<>();
    private static final Map<String, FogProbe> FOG_PROBES = new HashMap<>();
    private static FogProbe clearProbe;
    private static EffectProgram fogProgram;
    private static EffectProgram fogSamplesProgram;
    private static boolean fogBroken;
    /** The vanilla depth with translucent blocks taken out of it (see_through.fsh), for effects behind glass. */
    private static EffectProgram seeThroughProgram;
    private static boolean seeThroughBroken;
    private static int seeThroughFramebuffer;
    private static int seeThroughTexture;
    private static int seeThroughWidth;
    private static int seeThroughHeight;
    /** The probe's samples of the world image ({@code fog_probe_layout.glsl}), shared by every effect's probe. */
    private static int probeSamplesFramebuffer;
    private static int probeSamplesTexture;
    private static final int PROBE_SAMPLES_WIDTH = EffectFog.PROBE_COLUMNS;
    private static final int PROBE_SAMPLES_HEIGHT = EffectFog.SKY_BANDS * EffectFog.PROBE_ELEVATIONS + EffectFog.PROBE_ROWS;
    private static final Set<String> BROKEN = new HashSet<>();
    /** Terrain maps by file name; 0 for one that could not be loaded. */
    private static final Map<String, Integer> TERRAIN_MAPS = new HashMap<>();
    /** Texture unit of an effect's bake while the effect is drawn. */
    private static final int BAKE_UNIT = 15;
    /** Texture unit of a shader pack's light card while an effect is marched; the upsample pass has it otherwise. */
    private static final int LIGHT_CARD_UNIT = 4;
    /** Texture unit of the copy of the world image under an effect while it is drawn with steady edges. */
    private static final int BEHIND_UNIT = 16;
    /** Each effect's bake ({@link WorldEffect#bake}) by effect id; only for an effect whose bake shader linked. */
    private static final Map<String, Baked> BAKED = new HashMap<>();
    private static String loggedState = "";
    private static final int PROBE_WIDTH = 1 + EffectFog.SKY_BANDS;
    /** For the profile log: each effect's probe as last read back. */
    private static final Map<String, float[]> PROFILED_PROBES = new HashMap<>();
    private static boolean active;

    private WorldEffects() {}

    /** Whether an effect was in view last frame, for work during the world pass that only effects need. */
    public static boolean active() {
        return active;
    }

    /**
     * The shader pack whose clouds the effects in view are drawn behind, for work during the world pass that
     * only that needs; null when there is none.
     */
    public static PackClouds.Kind packCloudsWanted() {
        return active ? wantedPackClouds : null;
    }

    /** Called before the world is rendered, so LOD backends start the frame with no stale depth. */
    public static void beginFrame() {
        EffectProfile.world();
        LodDepth.beginFrame();
        CloudLayer.beginFrame();
        SceneDepth.beginFrame();
    }

    /**
     * An effect with something to draw: {@code rect} is where it is in view, {@code mirror} where its
     * reflection in water can be. Either may be null, not both.
     */
    private record Visible(WorldEffect effect, EffectCulling.ScreenRect rect, EffectCulling.ScreenRect mirror,
                           double distance) {
        /** The part of the view that has to do with the effect. */
        EffectCulling.ScreenRect seen() {
            return rect != null ? rect : mirror;
        }
    }

    /**
     * What every program needs to place a pixel in the world: the vanilla projection, the LOD depth and the
     * cloud layer of this frame, either of which may be null, the cloud height relative to the camera, and
     * the modelled fog with the part of the world its table covers (see {@link EffectFog#model}), or null,
     * whether a shader pack's clouds are bound in place of a cloud layer, whether the effects read their
     * fog probes this frame, and whether a shader pack's resolved scene distance is bound, with which effects
     * are steadied along terrain edges, and the world image's texture.
     */
    private record Scene(Matrix4f forward, Matrix4f inverse, LodDepth.Layer lod, CloudLayer.Layer clouds,
                         float cloudHeight, float cameraY, FogModel fog, BiomeFog biomeFog, FogTable.Range fogRange,
                         boolean packClouds, boolean probes, boolean edges, int lightCard, int color) {}

    /**
     * One effect's readings of the world image, side by side in a small texture: the fog measurement, then the
     * colour of the sky in each band of elevation, horizon first, with the colour of each band's bright parts
     * in a second row. All are smoothed over time, so each frame reads the previous results from one texture
     * and writes the new ones to the other.
     */
    private static final class FogProbe {
        final int[] textures = new int[2];
        final int[] framebuffers = new int[2];
        int current;
        long measuredNanos;
    }

    /** The texture an effect's bake is drawn into, kept from frame to frame. */
    private static final class Baked {
        int framebuffer;
        int texture;
        int width;
        int height;
        boolean colour;
        int slice;      // the next slice of a sliced bake to draw, -1 for all of it
    }

    /** Called once the world image is complete. The matrices are the ones vanilla terrain was drawn with. */
    public static void render(Minecraft client, Camera camera, Matrix4f view, Matrix4f projection,
                              Vector4f fogColor, float tickProgress) {
        active = false;
        if (failed || !ModConfig.effectsEnabled() || client.level == null || client.player == null) return;
        Vec3 cameraPos = camera.position();
        SceneDepth.convention(projection);
        Matrix4f viewProjection = new Matrix4f(projection).mul(view);
        PackWater water = water();
        List<Visible> visible = cull(client, cameraPos, viewProjection, water != null);
        if (visible.isEmpty()) {
            logState("none visible");
            return;
        }
        active = true;
        RenderTarget main = client.gameRenderer.mainRenderTarget();
        if (!(main.getColorTexture() instanceof FrameBufferAttachment color)
                || !(main.getDepthTexture() instanceof FrameBufferAttachment depth)) return;
        // Under a shader pack the effects are lit from that pack's sun path and matched to the sky it drew.
        boolean packLighting = ModConfig.effectPackLighting() && IrisSupport.shaderPackInUse();
        EffectFrame frame = new EffectFrame(cameraPos.x, cameraPos.y, cameraPos.z, client.level.getGameTime(),
                client.level.getOverworldClockTime(), tickProgress, client.level.getRainLevel(tickProgress),
                packLighting, packLighting ? IrisSupport.sunPathRotation() : 0,
                client.level.environmentAttributes()
                        .getValue(EnvironmentAttributes.FOG_START_DISTANCE, cameraPos),
                client.level.environmentAttributes()
                        .getValue(EnvironmentAttributes.FOG_END_DISTANCE, cameraPos));
        // An effect that has faded itself out is not drawn at all: no probe, no cloud layer, no march.
        visible.removeIf(entry -> !entry.effect().shown(frame));
        if (visible.isEmpty()) {
            active = false;
            logState("none visible");
            return;
        }
        float cloudHeight = client.level.environmentAttributes()
                .getValue(EnvironmentAttributes.CLOUD_HEIGHT, cameraPos) - (float) cameraPos.y;
        try {
            if (!created) create();
            draw(visible, frame, viewProjection, projection.m11(), cloudHeight,
                    client.options.getEffectiveRenderDistance() * 16f, fogColor, main, color.glId(),
                    SceneDepth.texture(depth.glId()), water);
        } catch (RuntimeException e) {
            failed = true;
            LOGGER.error("World effects disabled after a rendering error", e);
        }
    }

    /**
     * How the active shader pack's water reflects, or null when effects are not to be mirrored in it: no
     * pack, its reflections switched off, or ours.
     */
    private static PackWater water() {
        EffectFog.PackOptions pack = ModConfig.effectPackReflections() ? IrisSupport.packOptions() : null;
        if (pack == null) return null;
        // One reading of the options per loaded pack: changing an option reloads the pack.
        if (pack != waterPack) {
            waterPack = pack;
            packWater = PackWater.forPack(pack);
        }
        return packWater;
    }

    /**
     * Everything that can be decided without touching the GPU: config, region mask, distance and frustum.
     * With {@code reflections}, an effect outside the view is kept while its reflection in water may be in it.
     */
    private static List<Visible> cull(Minecraft client, Vec3 cameraPos, Matrix4f viewProjection,
                                      boolean reflections) {
        List<Visible> visible = new ArrayList<>();
        if (!WorldContextResolver.recognized(client)) return visible;
        VisibilitySnapshot snapshot = WynnVistaMod.refreshForRender(client);
        String dimension = client.level.dimension().identifier().toString();
        for (EffectArea area : EffectAreas.all()) {
            if (!ModConfig.areaEnabled(area.id())) continue;
            for (WorldEffect effect : area.effects()) {
                Visible seen = seen(effect, client, snapshot, dimension, cameraPos, viewProjection, reflections);
                if (seen != null) visible.add(seen);
            }
        }
        return visible;
    }

    /** One effect as it is to be drawn this frame, or null when it is switched off, hidden or out of view. */
    private static Visible seen(WorldEffect effect, Minecraft client, VisibilitySnapshot snapshot,
                                String dimension, Vec3 cameraPos, Matrix4f viewProjection, boolean reflections) {
        if (!ModConfig.effectEnabled(effect.id()) || !effect.hasContent() || BROKEN.contains(effect.shader())) return null;
        if (!EffectRegion.shows(snapshot, true, dimension, client.player.getX(), client.player.getZ(),
                effect.anchorX(), effect.anchorZ())) return null;
        if (!effect.inRange(cameraPos.x, cameraPos.y, cameraPos.z)) return null;
        double distance = Math.hypot(effect.anchorX() - cameraPos.x, effect.anchorZ() - cameraPos.z);
        WorldEffect.Bounds box = effect.viewBounds(cameraPos.x, cameraPos.y, cameraPos.z);
        EffectCulling.ScreenRect rect = EffectCulling.project(viewProjection,
                (float) (box.minX() - cameraPos.x), (float) (box.minY() - cameraPos.y),
                (float) (box.minZ() - cameraPos.z), (float) (box.maxX() - cameraPos.x),
                (float) (box.maxY() - cameraPos.y), (float) (box.maxZ() - cameraPos.z));
        EffectCulling.ScreenRect mirror = !reflections || !effect.reflects() ? null : EffectCulling.reflection(viewProjection,
                (float) (box.minX() - cameraPos.x), (float) (box.minZ() - cameraPos.z),
                (float) (box.maxX() - cameraPos.x), (float) (box.maxZ() - cameraPos.z));
        return rect == null && mirror == null ? null : new Visible(effect, rect, mirror, distance);
    }

    private static void draw(List<Visible> visible, EffectFrame frame, Matrix4f viewProjection, float projectionScaleY,
                             float cloudHeight, float viewDistance, Vector4f fogColor, RenderTarget main, int color,
                             int depth, PackWater water) {
        LodDepth.Layer lod = LodDepth.resolve();
        // WynnIris' own fog over the pack's image is known exactly, whatever the pack. What lies wholly in
        // its full strength would be drawn in the colour of the fog behind it, and is not drawn.
        BiomeFog biomeFog = ModConfig.effectFogModels() ? IrisSupport.biomeFog(viewDistance) : null;
        if (biomeFog != null) {
            List<Visible> shown = new ArrayList<>(visible.size());
            for (Visible entry : visible) {
                if (!biomeFog.hides(nearestDepth(entry.effect().bounds(), frame, viewProjection))) shown.add(entry);
            }
            if (shown.isEmpty()) {
                logState("none drawn: all " + visible.size() + " are in WynnIris' biome fog");
                return;
            }
            visible = shown;
        }
        // Water is where the depth with translucents differs from the depth without them: the pack's own
        // pair of depth buffers for the vanilla world, the LOD mod's for its terrain.
        int opaqueDepth = water == null ? 0 : IrisSupport.opaqueDepthTexture();
        boolean lodWater = lod != null && lod.knowsWater();
        if (opaqueDepth <= 0 && !lodWater) water = null;
        boolean mirrored = false;
        for (Visible entry : visible) mirrored |= water != null && entry.mirror() != null;
        CloudLayer.Layer clouds = CloudLayer.resolve();
        FogModel known = EffectFog.model(IrisSupport.packOptions(), lod);
        FogModel fog = ModConfig.effectFogModels() ? known : null;
        FogModel.Env env = FogModel.Env.of(frame.cameraY(), frame.rain(), frame.timeOfDay(),
                lod == null ? null : lod.backend(), lod == null ? 0 : lod.renderDistance());
        // A shader pack's own clouds, unless a cloud mod's layer is already there to be drawn behind.
        PackClouds packClouds = known == null || clouds != null || !ModConfig.effectPackClouds() || packCloudsBroken
                ? null : known.clouds(env, viewDistance);
        wantedPackClouds = packClouds == null ? null : packClouds.kind();
        int[] packTextures = packClouds == null ? null : IrisSupport.packCloudTextures(packClouds.kind());
        int width = main.width;
        int height = main.height;
        int resolvedDistance = known == null || !ModConfig.effectPackEdges() ? 0
                : resolvedDistance(known.resolvedDistanceBuffer(), width, height);
        // What the pack's light makes of a white surface, for effects that are lit by it.
        int lightCard = known == null || !frame.packLighting() ? 0
                : packBuffer(known.lightCardBuffer(), LIGHT_CARD_FORMAT, LIGHT_CARD_WIDTH, LIGHT_CARD_HEIGHT);
        logState(visible.size() + " drawn with " + (lod == null ? "vanilla depth only" : "vanilla + LOD depth")
                + (resolvedDistance != 0 ? ", edges steadied by the pack" : "")
                + (lightCard != 0 ? ", lit by the pack's light card" : "")
                + (SceneDepth.translucentPair() != null ? ", seen through glass" : "")
                + (clouds != null ? ", under a cloud layer" : packTextures != null ? ", under the pack's clouds" : "")
                + ", fog: " + (fog == null ? "measured" : fog.name())
                + (biomeFog == null ? "" : ", under WynnIris' biome fog")
                + (!mirrored ? "" : ", mirrored in " + (opaqueDepth > 0 && lodWater ? "vanilla and LOD"
                : lodWater ? "LOD" : "vanilla") + " water"));
        List<WorldEffect.Bounds> boxes = new ArrayList<>(visible.size());
        for (Visible entry : visible) boxes.add(entry.effect().bounds());
        // The probe is read for the fog when that is measured, for the fog's colour when a model does not know
        // it (a shader pack's sky), and for the sky that lights the effects under a pack; otherwise not at all.
        boolean probes = fog == null || fog.measured() || fog.colour() == null || frame.packLighting();
        Scene scene = new Scene(viewProjection, new Matrix4f(viewProjection).invert(), lod, clouds, cloudHeight,
                (float) frame.cameraY(), fog, biomeFog,
                FogTable.range(frame.cameraX(), frame.cameraZ(), boxes), packTextures != null, probes,
                resolvedDistance != 0, lightCard, color);

        GlState saved = GlState.capture();
        try {
            GL11C.glDisable(GL11C.GL_DEPTH_TEST);
            GL11C.glDisable(GL11C.GL_CULL_FACE);
            GL11C.glDisable(GL11C.GL_STENCIL_TEST);
            GL11C.glDepthMask(false);
            GL11C.glColorMask(true, true, true, true);
            // From here on the depth the effects stop at is the one with glass taken out of it, where known.
            depth = seeThrough(depth, scene.inverse());
            GL11C.glEnable(GL11C.GL_BLEND);
            GL20C.glBlendEquationSeparate(GL14C.GL_FUNC_ADD, GL14C.GL_FUNC_ADD);
            bind(0, GL11C.GL_TEXTURE_2D, depth);
            bind(1, GL11C.GL_TEXTURE_2D, lod == null ? depth : lod.textureId());
            bind(2, GL12C.GL_TEXTURE_3D, noiseTexture);
            bind(7, GL11C.GL_TEXTURE_2D, clouds == null ? depth : clouds.terrainDepthTexture());
            bind(8, GL11C.GL_TEXTURE_2D, clouds == null ? depth : clouds.depthTexture());
            bind(9, GL11C.GL_TEXTURE_2D, clouds == null ? depth : clouds.colorTexture());
            bind(10, GL11C.GL_TEXTURE_2D, fogTable);
            // A pair that is one texture twice never differs, so nothing is taken for water there.
            bind(11, GL11C.GL_TEXTURE_2D, opaqueDepth > 0 ? opaqueDepth : depth);
            bind(12, GL11C.GL_TEXTURE_2D, lod == null ? depth : lodWater ? lod.surfaceTextureId() : lod.textureId());
            bind(13, GL11C.GL_TEXTURE_2D, lod == null ? depth : lodWater ? lod.opaqueTextureId() : lod.textureId());
            if (fog != null) uploadFogTable(fog, env, scene.fogRange());
            GL30C.glBindVertexArray(vertexArray);
            EffectProfile.begin();
            if (EffectProfile.ENABLED) {
                EffectProfile.note(String.format("camera %.1f %.1f %.1f", frame.cameraX(), frame.cameraY(), frame.cameraZ()));
            }
            if (packTextures != null) {
                readPackClouds(packClouds, packTextures, width, height, visible);
                EffectProfile.mark("pack clouds");
            }

            // The fog already in the image is measured before anything is drawn over it.
            GL11C.glDisable(GL11C.GL_BLEND);
            GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
            float reference = SmokePlume.skyReference(SmokePlume.lighting(frame));
            if (probes) {
                for (Visible entry : visible) measureFog(entry, scene, color, reference);
                EffectProfile.mark("fog probes");
            } else {
                clearProbe();
            }
            for (Visible entry : visible) bake(entry.effect(), frame);
            GL11C.glEnable(GL11C.GL_BLEND);
            // The probes read the world image on this unit; the effects are about to be drawn into that image.
            bind(5, GL11C.GL_TEXTURE_2D, resolvedDistance != 0 ? resolvedDistance : depth);

            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
            // Attached anew every frame. The game recreates its framebuffer's textures when the view is resized,
            // which a screenshot or video mod does for a single frame, and the new texture may be given the name
            // of the old one: an attachment kept by name would then still be the deleted texture, and the
            // effects would be drawn into an image nobody sees.
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0,
                    GL11C.GL_TEXTURE_2D, color, 0);
            GL11C.glViewport(0, 0, width, height);
            GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
            // Premultiplied colour over the world image; the target's alpha is left alone.
            GL14C.glBlendFuncSeparate(GL11C.GL_ONE, GL11C.GL_ONE_MINUS_SRC_ALPHA, GL11C.GL_ZERO, GL11C.GL_ONE);
            // Reflections first: an effect in front of the water it is mirrored in is drawn over them.
            if (mirrored) {
                for (Visible entry : visible) {
                    if (entry.mirror() != null) {
                        shade(entry, entry.mirror(), water, scene, frame, env, fogColor, reference, projectionScaleY,
                                width, height);
                        EffectProfile.mark(entry.effect().id() + " reflection");
                    }
                }
            }
            for (Visible entry : visible) {
                if (entry.rect() != null) {
                    shade(entry, entry.rect(), null, scene, frame, env, fogColor, reference, projectionScaleY, width,
                            height);
                    EffectProfile.mark(entry.effect().id());
                }
            }
            EffectProfile.end();
        } finally {
            saved.restore();
        }
    }

    /** Blocks in front of the camera, along its view axis, of the nearest corner of a box; negative behind it. */
    private static double nearestDepth(WorldEffect.Bounds box, EffectFrame frame, Matrix4f viewProjection) {
        double nearest = Double.MAX_VALUE;
        Vector4f corner = new Vector4f();
        for (int i = 0; i < 8; i++) {
            corner.set((float) (((i & 1) == 0 ? box.minX() : box.maxX()) - frame.cameraX()),
                    (float) (((i & 2) == 0 ? box.minY() : box.maxY()) - frame.cameraY()),
                    (float) (((i & 4) == 0 ? box.minZ() : box.maxZ()) - frame.cameraZ()), 1).mul(viewProjection);
            nearest = Math.min(nearest, corner.w);
        }
        return nearest;
    }

    /**
     * Draws one effect into {@code rect} of the world image, or with {@code water} its reflection in the
     * water there. The world image is bound and blending is set for premultiplied colour. {@code reference}
     * is the effects' own brightness now ({@link SmokePlume#skyReference}).
     */
    private static void shade(Visible entry, EffectCulling.ScreenRect rect, PackWater water, Scene scene,
                              EffectFrame frame, FogModel.Env env, Vector4f fogColor, float reference,
                              float projectionScaleY, int width, int height) {
        WorldEffect effect = entry.effect();
        EffectProgram program = program(effect, effect.shader());
        if (program == null) return;
        int terrainMap = effect.terrainMap() == null ? 0 : terrainMap(effect);
        if (effect.terrainMap() != null && terrainMap == 0) return;
        Baked baked = effect.bake() == null ? null : BAKED.get(effect.id());
        if (effect.bake() != null && baked == null) return;
        // Only the pixels the effect's box can cover are shaded at all.
        int x0 = Math.max(0, (int) Math.floor(rect.minX() * width) - 1);
        int y0 = Math.max(0, (int) Math.floor(rect.minY() * height) - 1);
        int x1 = Math.min(width, (int) Math.ceil(rect.maxX() * width) + 1);
        int y1 = Math.min(height, (int) Math.ceil(rect.maxY() * height) + 1);
        if (x1 <= x0 || y1 <= y0) return;
        boolean mirror = water != null;
        // A reflection is rippled and faint, and is marched with half the samples and the finest detail left out.
        int steps = EffectCulling.steps(mirror ? ModConfig.effectSteps() / 2 : ModConfig.effectSteps(),
                Math.max(x1 - x0, y1 - y0));
        int octaves = Math.max(2, EffectCulling.octaves(entry.distance(), projectionScaleY, height) - (mirror ? 1 : 0));
        // A large effect is marched at half resolution and upsampled; a small one is drawn directly, and so
        // is a reflection, which only costs anything on the water it is in.
        boolean half = !mirror && effect.halfResolution()
                && (long) (x1 - x0) * (y1 - y0) > HALF_RESOLUTION_COVERAGE * width * height;
        int targetWidth = half ? (width + 1) / 2 : width;
        int targetHeight = half ? (height + 1) / 2 : height;

        // An edge pixel is taken apart into its two surfaces from the image as it is before this effect.
        if (scene.edges() && !mirror) copyBehind(scene.color(), width, height, x0, y0, x1, y1);
        program.use();
        setScene(program, scene, targetWidth, targetHeight);
        // A reflection is cut off by what the reflected ray meets, and a half-resolution march is put on the
        // edges when it is upsampled.
        program.set("uEdges", scene.edges() && !mirror && !half ? 1f : 0f);
        program.set("uEdgePower", effect.edgeSharePower());
        if (mirror) {
            program.set("uMirror", 1, (float) ((Math.floorMod(frame.worldTime(), RIPPLE_TICKS) + frame.tickProgress()) / 20.0));
            program.set("uMirrorCamera", (float) (frame.cameraX() - Math.floor(frame.cameraX() / RIPPLE_PERIOD) * RIPPLE_PERIOD),
                    0, (float) (frame.cameraZ() - Math.floor(frame.cameraZ() / RIPPLE_PERIOD) * RIPPLE_PERIOD));
            program.set("uWater", water.base(), water.power(), water.strength());
        }
        program.set("uNoise", 2);
        // A probe that is not read this frame may hold an old measurement, so a clear one is bound instead.
        FogProbe probe = scene.probes() ? FOG_PROBES.get(effect.id()) : clearProbe();
        bind(6, GL11C.GL_TEXTURE_2D, probe.textures[probe.current]);
        program.set("uFogProbe", 6);
        program.set("uReference", reference);
        program.set("uFogColor", fogColor.x, fogColor.y, fogColor.z);
        program.set("uSteps", steps);
        program.set("uOctaves", octaves);
        program.set("uPixelSize", (float) (entry.distance() * 2 / (projectionScaleY * height)));
        WorldEffect.Bounds box = effect.viewBounds(frame.cameraX(), frame.cameraY(), frame.cameraZ());
        program.set("uBoxMin", (float) (box.minX() - frame.cameraX()), (float) (box.minY() - frame.cameraY()),
                (float) (box.minZ() - frame.cameraZ()));
        program.set("uBoxMax", (float) (box.maxX() - frame.cameraX()), (float) (box.maxY() - frame.cameraY()),
                (float) (box.maxZ() - frame.cameraZ()));
        effect.upload(program, frame);
        if (terrainMap != 0) {
            bind(14, GL11C.GL_TEXTURE_2D, terrainMap);
            program.set("uTerrainMap", 14);
        }
        if (baked != null) {
            bind(BAKE_UNIT, GL11C.GL_TEXTURE_2D, baked.texture);
            program.set("uBake", BAKE_UNIT);
        }
        if (scene.lightCard() != 0) {
            bind(LIGHT_CARD_UNIT, GL11C.GL_TEXTURE_2D, scene.lightCard());
            program.set("uLightCardOn", 1f);
        }
        if (half) {
            // The shader from before the performance work is timed with the path it had.
            drawHalfResolution(program, scene, effect.edgeSharePower(), width, height, x0, y0, x1, y1,
                    mirror ? null : effect.id(), !effect.shader().endsWith("_base.fsh"));
        } else {
            GL11C.glScissor(x0, y0, x1 - x0, y1 - y0);
            GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        }
        float[] probed = scene.probes() ? PROFILED_PROBES.get(effect.id()) : null;
        if (EffectProfile.ENABLED && !mirror) {
            EffectProfile.detail(effect.id(), (x1 - x0) + "x" + (y1 - y0) + " px of " + width + "x" + height
                    + (half ? " at half resolution, second pass on " + secondPassPixels + " px, " : ", ") + steps + " steps, " + octaves + " octaves, "
                    + effect.shader()
                    + (probed == null ? ", no probe read" : String.format(
                    ", probe rgb %.2f %.2f %.2f visibility %.2f, sky from the horizon up",
                    probed[0], probed[1], probed[2], probed[3]) + profiledSky(probed))
                    + modelledAt(scene.fog(), env, entry.distance(), box));
        }
    }

    private static void setScene(EffectProgram program, Scene scene, int targetWidth, int targetHeight) {
        LodDepth.Layer lod = scene.lod();
        CloudLayer.Layer clouds = scene.clouds();
        program.set("uSceneDepth", 0);
        program.set("uLodDepth", 1);
        program.set("uTerrainDepth", 7);
        program.set("uCloudDepth", 8);
        program.set("uCloudColor", 9);
        program.set("uOpaqueDepth", 11);
        program.set("uLodSurface", 12);
        program.set("uLodOpaque", 13);
        program.set("uMirror", 0, 0);
        program.set("uSceneInverse", scene.inverse());
        program.set("uSceneDepthParams", SceneDepth.farDepth(), SceneDepth.zeroToOne() ? 1 : 0);
        program.set("uLodInverse", lod == null ? scene.inverse() : lod.inverseViewProjection());
        program.set("uLodParams", lod == null ? 0 : 1, lod == null ? 1 : lod.clearDepth(),
                lod != null && lod.zeroToOne() ? 1 : 0);
        // 1: a cloud mod's layer with its own depth, 2: a shader pack's clouds as distance and opacity.
        program.set("uCloudParams", clouds != null ? 1 : scene.packClouds() ? 2 : 0,
                clouds != null && clouds.colorInImage() ? 1 : 0, scene.cloudHeight());
        program.set("uSceneForward", scene.forward());
        FogModel fog = scene.fog();
        FogTable.Range range = scene.fogRange();
        program.set("uFogTable", 10);
        float[] fogColour = fog == null ? null : fog.colour();
        if (fog == null) {
            program.set("uFogTableRange", 0, 0, 0, 0);
        } else {
            program.set("uFogTableRange", 1 / range.maxAlong(), range.minY() - scene.cameraY(),
                    1 / (range.maxY() - range.minY()), fog.measured() ? 1 : 0);
        }
        if (fogColour == null) program.set("uFogTableColor", 0, 0, 0, 0);
        else program.set("uFogTableColor", fogColour[0], fogColour[1], fogColour[2], 1);
        BiomeFog biomeFog = scene.biomeFog();
        if (biomeFog == null) {
            program.set("uBiomeFog", 0, 0, 0, 1);
        } else {
            program.set("uBiomeFog", biomeFog.start(), biomeFog.inverseDepth(), biomeFog.strength(),
                    biomeFog.reach());
            program.set("uBiomeFogColor", biomeFog.red(), biomeFog.green(), biomeFog.blue());
        }
        program.set("uViewSize", (float) targetWidth, (float) targetHeight);
        program.set("uSceneResolved", 5);
        program.set("uEdges", 0f);
        program.set("uLightCard", LIGHT_CARD_UNIT);
        program.set("uLightCardOn", 0f);
        program.set("uFixup", 0f);
        program.set("uBehind", BEHIND_UNIT);
    }

    /**
     * GL name of the active shader pack's {@code colortex<index>} when it holds the distance to the scene
     * resolved over frames, 0 when it does not. Which pack is running is not asked: the buffer has to be there,
     * of the view's size and in {@link #RESOLVED_DISTANCE_FORMAT}, which no buffer of stock Photon is.
     */
    private static int resolvedDistance(int index, int width, int height) {
        return packBuffer(index, RESOLVED_DISTANCE_FORMAT, width, height);
    }

    /**
     * GL name of the active shader pack's {@code colortex<index>} when it has that internal format and size,
     * 0 when it does not or there is no such buffer.
     */
    private static int packBuffer(int index, int format, int width, int height) {
        int texture = index < 0 ? 0 : IrisSupport.packColorTexture(index);
        if (texture <= 0) return 0;
        int active = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE5);
        int bound = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        boolean held = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT)
                == format
                && GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH) == width
                && GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT) == height;
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, bound);
        GL13C.glActiveTexture(active);
        return held ? texture : 0;
    }

    /**
     * The vanilla depth with the game's translucent blocks taken out of it ({@code see_through.fsh}), so that
     * effects behind glass are drawn; {@code depth} itself when the depth around the translucent blocks was not
     * kept this frame or the shader is unusable. Units 0, 3 and 4, the bound framebuffer, the viewport,
     * scissor and blending are set up again by the caller afterwards.
     */
    private static int seeThrough(int depth, Matrix4f inverse) {
        int[] pair = SceneDepth.translucentPair();
        if (pair == null || seeThroughBroken) return depth;
        if (seeThroughProgram == null) {
            try {
                seeThroughProgram = EffectProgram.link("see_through.fsh");
            } catch (RuntimeException e) {
                seeThroughBroken = true;
                LOGGER.error("World effects will not be seen through glass: its shader is unusable", e);
                return depth;
            }
        }
        GL13C.glActiveTexture(GL13C.GL_TEXTURE3);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, depth);
        int width = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH);
        int height = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT);
        if (width <= 0 || height <= 0) return depth;
        if (seeThroughFramebuffer == 0 || width != seeThroughWidth || height != seeThroughHeight) {
            if (seeThroughFramebuffer == 0) {
                seeThroughFramebuffer = GL30C.glGenFramebuffers();
                seeThroughTexture = GL11C.glGenTextures();
            }
            seeThroughWidth = 0;
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, seeThroughTexture);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            resetUnpack();
            // Full floats: a 24-bit depth is kept exactly, and the far plane's 1.0 stays 1.0.
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R32F, width, height, 0, GL11C.GL_RED,
                    GL11C.GL_FLOAT, (ByteBuffer) null);
            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, seeThroughFramebuffer);
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    seeThroughTexture, 0);
            if (GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("See-through depth buffer is incomplete");
            }
            seeThroughWidth = width;
            seeThroughHeight = height;
        }
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, seeThroughFramebuffer);
        GL11C.glViewport(0, 0, width, height);
        GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GL11C.glDisable(GL11C.GL_BLEND);
        bind(0, GL11C.GL_TEXTURE_2D, depth);
        bind(3, GL11C.GL_TEXTURE_2D, pair[0]);
        bind(4, GL11C.GL_TEXTURE_2D, pair[1]);
        seeThroughProgram.use();
        seeThroughProgram.set("uFinal", 0);
        seeThroughProgram.set("uBefore", 3);
        seeThroughProgram.set("uAfter", 4);
        seeThroughProgram.set("uSceneInverse", inverse);
        seeThroughProgram.set("uSceneDepthParams", SceneDepth.farDepth(), SceneDepth.zeroToOne() ? 1 : 0);
        GL30C.glBindVertexArray(vertexArray);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        return seeThroughTexture;
    }

    /**
     * Updates an effect's fog probe from the finished world image: how much detail the terrain at the
     * effect's distance still has, and its colour, and the sky at the horizon with {@code reference}, the
     * effects' own brightness now ({@link SmokePlume#skyReference}). The image is sampled one sample per pixel
     * ({@code fog_probe_samples.fsh}), so the GPU reads all of it at once, and the samples are added up into the
     * probe ({@code fog_probe.fsh}). If either shader is unusable the probe keeps its initial "clear".
     */
    private static void measureFog(Visible entry, Scene scene, int color, float reference) {
        FogProbe probe = FOG_PROBES.computeIfAbsent(entry.effect().id(), id -> createFogProbe());
        if (fogBroken) return;
        if (fogProgram == null) {
            try {
                fogSamplesProgram = EffectProgram.link("fog_probe_samples.fsh");
                fogProgram = EffectProgram.link("fog_probe.fsh");
                createProbeSamples();
            } catch (RuntimeException e) {
                fogBroken = true;
                LOGGER.error("World effects will ignore fog: the fog probe shader is unusable", e);
                return;
            }
        }
        long now = System.nanoTime();
        float rate = probe.measuredNanos == 0 ? 1 : EffectFog.rate((now - probe.measuredNanos) / 1.0e9);
        probe.measuredNanos = now;
        EffectFog.Band band = EffectFog.band(entry.distance());
        EffectFog.Columns columns = EffectFog.columns(entry.seen());

        // With a model the amount of fog is known and is not measured.
        int mode = scene.fog() != null && !scene.fog().measured() ? 1 : 0;

        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, probeSamplesFramebuffer);
        GL11C.glViewport(0, 0, PROBE_SAMPLES_WIDTH, PROBE_SAMPLES_HEIGHT);
        bind(5, GL11C.GL_TEXTURE_2D, color);
        fogSamplesProgram.use();
        setScene(fogSamplesProgram, scene, 1, 1);
        fogSamplesProgram.set("uSceneColor", 5);
        fogSamplesProgram.set("uColumns", columns.min(), columns.max());
        fogSamplesProgram.set("uBand", band.near(), band.far());
        fogSamplesProgram.set("uProbeMode", mode);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);

        int previous = probe.current;
        probe.current = 1 - previous;
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, probe.framebuffers[probe.current]);
        GL11C.glViewport(0, 0, PROBE_WIDTH, 2);
        bind(3, GL11C.GL_TEXTURE_2D, probeSamplesTexture);
        bind(6, GL11C.GL_TEXTURE_2D, probe.textures[previous]);
        fogProgram.use();
        fogProgram.set("uSamples", 3);
        fogProgram.set("uPrevious", 6);
        fogProgram.set("uContrast", EffectFog.CONTRAST_GONE, EffectFog.CONTRAST_CLEAR);
        fogProgram.set("uRate", rate);
        fogProgram.set("uReference", reference);
        fogProgram.set("uProbeMode", mode);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);

        if (EffectProfile.sampling()) {
            float[] probed = PROFILED_PROBES.computeIfAbsent(entry.effect().id(), id -> new float[PROBE_WIDTH * 2 * 4]);
            int packBuffer = GL11C.glGetInteger(GL21C.GL_PIXEL_PACK_BUFFER_BINDING);
            GL21C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
            // A row at a time: whatever row length the game left set for reading pixels then does not matter.
            float[] row = new float[PROBE_WIDTH * 4];
            for (int y = 0; y < 2; y++) {
                GL11C.glReadPixels(0, y, PROBE_WIDTH, 1, GL11C.GL_RGBA, GL11C.GL_FLOAT, row);
                System.arraycopy(row, 0, probed, y * row.length, row.length);
            }
            GL21C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, packBuffer);
        }
    }

    /**
     * For the profile log: the probe's sky colour in each band of elevation, "-" where none was seen, then
     * the colour of each band's bright parts.
     */
    private static String profiledSky(float[] probed) {
        StringBuilder sky = new StringBuilder();
        for (int texel = 1; texel < PROBE_WIDTH * 2; texel++) {
            if (texel == PROBE_WIDTH) sky.append(", bright parts");
            else sky.append(probed[texel * 4] < 0 ? " -" : String.format(" %.2f/%.2f/%.2f",
                    probed[texel * 4], probed[texel * 4 + 1], probed[texel * 4 + 2]));
        }
        return sky.toString();
    }

    private static void createProbeSamples() {
        probeSamplesTexture = GL11C.glGenTextures();
        GL13C.glActiveTexture(GL13C.GL_TEXTURE3);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, probeSamplesTexture);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        resetUnpack();
        // Full floats: the probe then adds up exactly what was sampled. Every sample starts as "nothing seen":
        // the sample pass of the very first frame was seen to leave the texture unwritten, and zeros there read
        // as a black sky that the probe then held.
        float[] nothing = new float[PROBE_SAMPLES_WIDTH * PROBE_SAMPLES_HEIGHT * 4];
        Arrays.fill(nothing, -1);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RGBA32F, PROBE_SAMPLES_WIDTH, PROBE_SAMPLES_HEIGHT, 0,
                GL11C.GL_RGBA, GL11C.GL_FLOAT, nothing);
        probeSamplesFramebuffer = GL30C.glGenFramebuffers();
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, probeSamplesFramebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                probeSamplesTexture, 0);
        if (GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Fog probe sample buffer is incomplete");
        }
    }

    /**
     * A probe that has seen no sky and measured no fog, for effects whose own probe is not read. Created before
     * the effects are drawn, as creating it binds its own buffers.
     */
    private static FogProbe clearProbe() {
        if (clearProbe == null) clearProbe = createFogProbe();
        return clearProbe;
    }

    private static FogProbe createFogProbe() {
        FogProbe probe = new FogProbe();
        GL13C.glActiveTexture(GL13C.GL_TEXTURE6);
        resetUnpack();
        // No colour seen yet anywhere, full visibility.
        float[] unseen = new float[PROBE_WIDTH * 2 * 4];
        for (int i = 0; i < unseen.length; i++) unseen[i] = i % 4 == 3 ? 1 : -1;
        for (int i = 0; i < 2; i++) {
            probe.textures[i] = GL11C.glGenTextures();
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, probe.textures[i]);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            // Full floats: at high frame rates each step of the smoothing is smaller than a half float can
            // hold near 1.
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RGBA32F, PROBE_WIDTH, 2, 0, GL11C.GL_RGBA,
                    GL11C.GL_FLOAT, unseen);
            probe.framebuffers[i] = GL30C.glGenFramebuffers();
            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, probe.framebuffers[i]);
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    probe.textures[i], 0);
            if (GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Fog probe buffer is incomplete");
            }
        }
        return probe;
    }

    /** For the profile log: the modelled fog at the effect's distance, at the foot and the top of its box. */
    private static String modelledAt(FogModel fog, FogModel.Env env, double distance, WorldEffect.Bounds box) {
        if (fog == null) return "";
        float[] foot = new float[2];
        float[] top = new float[2];
        fog.sample(env, distance, box.minY(), foot);
        fog.sample(env, distance, box.maxY(), top);
        return String.format(", %s haze %.2f-%.2f fade %.2f-%.2f", fog.name(), foot[0], top[0], foot[1], top[1]);
    }

    /**
     * Samples the fog model into its texture, on unit 10. The table is kept while the model, the frame's
     * environment and the range are the ones it was built from.
     */
    private static void uploadFogTable(FogModel fog, FogModel.Env env, FogTable.Range range) {
        if (fog.equals(tableModel) && env.equals(tableEnv) && range.equals(tableRange)) return;
        tableModel = fog;
        tableEnv = env;
        tableRange = range;
        GL13C.glActiveTexture(GL13C.GL_TEXTURE10);
        resetUnpack();
        GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, FogTable.WIDTH, FogTable.HEIGHT, GL30C.GL_RG,
                GL11C.GL_FLOAT, FogTable.build(fog, env, range));
    }

    /** Client memory, tightly packed: Minecraft leaves its own unpack state behind. */
    private static void resetUnpack() {
        GL21C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 1);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
        GL11C.glPixelStorei(GL12C.GL_UNPACK_IMAGE_HEIGHT, 0);
        GL11C.glPixelStorei(GL12C.GL_UNPACK_SKIP_IMAGES, 0);
    }

    /**
     * Copies the world image under {@code x0..x1, y0..y1}, and the pixel around it, into a texture of its own
     * and binds that on {@link #BEHIND_UNIT}: the effect's edge pixels read the image as it was before the
     * effect, around themselves ({@code edgeOnImage()} in {@code scene.glsl}), and cannot read the image they
     * are drawn into. Leaves the world image's framebuffer bound.
     */
    private static void copyBehind(int color, int width, int height, int x0, int y0, int x1, int y1) {
        int format = textureFormat(color);
        if (behindFramebuffer == 0) {
            behindFramebuffer = GL30C.glGenFramebuffers();
            behindTexture = GL11C.glGenTextures();
        }
        if (width != behindWidth || height != behindHeight || format != behindFormat) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + BEHIND_UNIT);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, behindTexture);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            resetUnpack();
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, format, width, height, 0, GL11C.GL_RGBA,
                    GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, behindFramebuffer);
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    behindTexture, 0);
            behindWidth = width;
            behindHeight = height;
            behindFormat = format;
        }
        int cx0 = Math.max(0, x0 - 1);
        int cy0 = Math.max(0, y0 - 1);
        int cx1 = Math.min(width, x1 + 1);
        int cy1 = Math.min(height, y1 + 1);
        GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, behindFramebuffer);
        GL30C.glBlitFramebuffer(cx0, cy0, cx1, cy1, cx0, cy0, cx1, cy1, GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_NEAREST);
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
        bind(BEHIND_UNIT, GL11C.GL_TEXTURE_2D, behindTexture);
    }

    /** Internal format of a 2D texture. */
    private static int textureFormat(int texture) {
        int active = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + BEHIND_UNIT);
        int bound = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        int format = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, bound);
        GL13C.glActiveTexture(active);
        return format;
    }

    /**
     * Marches the bound effect into a half-size buffer, then composites it over the world image with
     * {@code upsample.fsh}. Called with the effect's program bound and its uniforms set for the half-size target.
     * With {@code profiled}, the effect's id, the profile gets the march and the upsample as parts of their own,
     * and what the caller marks under the id alone is the second pass.
     */
    private static void drawHalfResolution(EffectProgram program, Scene scene, float edgePower, int width, int height,
                                           int x0, int y0, int x1, int y1, String profiled, boolean stencil) {
        int lowWidth = (width + 1) / 2;
        int lowHeight = (height + 1) / 2;
        if (lowFramebuffer == 0 || lowWidth != lowSizeX || lowHeight != lowSizeY) createLowResolution(lowWidth, lowHeight);
        if (upsample == null) upsample = EffectProgram.link("upsample.fsh");

        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, lowFramebuffer);
        GL11C.glViewport(0, 0, lowWidth, lowHeight);
        // Two texels wider than the effect, so the upsample always finds marched neighbours: it looks one
        // texel past the four around a pixel.
        int lx0 = Math.max(0, x0 / 2 - 2);
        int ly0 = Math.max(0, y0 / 2 - 2);
        GL11C.glScissor(lx0, ly0, Math.min(lowWidth, (x1 + 1) / 2 + 2) - lx0, Math.min(lowHeight, (y1 + 1) / 2 + 2) - ly0);
        GL11C.glDisable(GL11C.GL_BLEND);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        if (profiled != null) EffectProfile.mark(profiled + " half-size march");

        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        GL11C.glViewport(0, 0, width, height);
        GL11C.glScissor(x0, y0, x1 - x0, y1 - y0);
        GL11C.glEnable(GL11C.GL_BLEND);
        // The upsample takes down in the stencil every pixel it covers, and the second pass is then drawn on
        // the others alone. Left to find them by itself, with a test and a discard at the head of the effect's
        // shader, it cost a third as much again as the march, however few they were.
        boolean marked = stencil && coverStencil(width, height);
        int[] kept = marked ? stencilState() : null;
        if (marked) {
            GL11C.glEnable(GL11C.GL_STENCIL_TEST);
            GL11C.glStencilMask(0xFF);
            GL11C.glClearStencil(0);
            GL11C.glClear(GL11C.GL_STENCIL_BUFFER_BIT);
            GL11C.glStencilFunc(GL11C.GL_ALWAYS, 1, 0xFF);
            GL11C.glStencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_REPLACE);
        }
        bind(3, GL11C.GL_TEXTURE_2D, lowColor);
        bind(4, GL11C.GL_TEXTURE_2D, lowDistance);
        upsample.use();
        setScene(upsample, scene, width, height);
        upsample.set("uEdges", scene.edges() ? 1f : 0f);
        upsample.set("uEdgePower", edgePower);
        upsample.set("uLowColor", 3);
        upsample.set("uLowDistance", 4);
        upsample.set("uMarkCovered", marked ? 1f : 0f);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        if (marked) {
            GL11C.glStencilFunc(GL11C.GL_NOTEQUAL, 1, 0xFF);
            GL11C.glStencilOp(GL11C.GL_KEEP, GL11C.GL_KEEP, GL11C.GL_KEEP);
        }
        if (profiled != null) EffectProfile.mark(profiled + " upsample");

        // The pixels that none of the marches around them serve, a thin bar or a gap between bars, are left
        // out by the upsample and marched here, each by itself at full size.
        program.use();
        bind(3, GL11C.GL_TEXTURE_2D, lowDistance);
        if (scene.lightCard() != 0) bind(LIGHT_CARD_UNIT, GL11C.GL_TEXTURE_2D, scene.lightCard());
        program.set("uLowDistance", 3);
        program.set("uViewSize", (float) width, (float) height);
        program.set("uEdges", scene.edges() ? 1f : 0f);
        program.set("uFixup", marked ? 2f : 1f);
        boolean counted = profiled != null && EffectProfile.sampling();
        if (counted) {
            if (secondPassQuery == 0) secondPassQuery = GL15C.glGenQueries();
            GL15C.glBeginQuery(GL15C.GL_SAMPLES_PASSED, secondPassQuery);
        }
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        if (counted) {
            GL15C.glEndQuery(GL15C.GL_SAMPLES_PASSED);
            secondPassPixels = GL15C.glGetQueryObjecti(secondPassQuery, GL15C.GL_QUERY_RESULT);
        }
        program.set("uFixup", 0f);
        if (marked) {
            GL11C.glDisable(GL11C.GL_STENCIL_TEST);
            restoreStencil(kept);
        }
    }

    /**
     * Gives the effects' framebuffer, which is bound, a stencil of the view's size. False where that cannot be
     * had: the second pass then finds its pixels by itself, as it did.
     */
    private static boolean coverStencil(int width, int height) {
        if (coverBroken) return false;
        if (coverStencil != 0 && width == coverWidth && height == coverHeight) return true;
        int bound = GL11C.glGetInteger(GL30C.GL_RENDERBUFFER_BINDING);
        if (coverStencil == 0) coverStencil = GL30C.glGenRenderbuffers();
        GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, coverStencil);
        GL30C.glRenderbufferStorage(GL30C.GL_RENDERBUFFER, GL30C.GL_DEPTH24_STENCIL8, width, height);
        GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, bound);
        GL30C.glFramebufferRenderbuffer(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_STENCIL_ATTACHMENT,
                GL30C.GL_RENDERBUFFER, coverStencil);
        coverWidth = width;
        coverHeight = height;
        if (GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            GL30C.glFramebufferRenderbuffer(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_STENCIL_ATTACHMENT,
                    GL30C.GL_RENDERBUFFER, 0);
            coverBroken = true;
            LOGGER.warn("No stencil for the world effects' framebuffer: the half-resolution path goes without");
            return false;
        }
        return true;
    }

    private static final int[] STENCIL_STATE = {
            GL11C.GL_STENCIL_FUNC, GL11C.GL_STENCIL_REF, GL11C.GL_STENCIL_VALUE_MASK, GL11C.GL_STENCIL_FAIL,
            GL11C.GL_STENCIL_PASS_DEPTH_FAIL, GL11C.GL_STENCIL_PASS_DEPTH_PASS, GL11C.GL_STENCIL_WRITEMASK,
            GL20C.GL_STENCIL_BACK_FUNC, GL20C.GL_STENCIL_BACK_REF, GL20C.GL_STENCIL_BACK_VALUE_MASK,
            GL20C.GL_STENCIL_BACK_FAIL, GL20C.GL_STENCIL_BACK_PASS_DEPTH_FAIL, GL20C.GL_STENCIL_BACK_PASS_DEPTH_PASS,
            GL20C.GL_STENCIL_BACK_WRITEMASK, GL11C.GL_STENCIL_CLEAR_VALUE};

    /** The game's stencil function, operations, masks and clear value, front and back. */
    private static int[] stencilState() {
        int[] state = new int[STENCIL_STATE.length];
        for (int i = 0; i < state.length; i++) state[i] = GL11C.glGetInteger(STENCIL_STATE[i]);
        return state;
    }

    private static void restoreStencil(int[] state) {
        GL20C.glStencilFuncSeparate(GL11C.GL_FRONT, state[0], state[1], state[2]);
        GL20C.glStencilOpSeparate(GL11C.GL_FRONT, state[3], state[4], state[5]);
        GL20C.glStencilMaskSeparate(GL11C.GL_FRONT, state[6]);
        GL20C.glStencilFuncSeparate(GL11C.GL_BACK, state[7], state[8], state[9]);
        GL20C.glStencilOpSeparate(GL11C.GL_BACK, state[10], state[11], state[12]);
        GL20C.glStencilMaskSeparate(GL11C.GL_BACK, state[13]);
        GL11C.glClearStencil(state[14]);
    }

    /**
     * Draws the pack's cloud buffers into a view-sized texture of distance and opacity ({@code pack_clouds.fsh})
     * and binds it where a cloud layer's colour would be. Only the part of the view the effects in {@code visible}
     * can cover is drawn; the rest of the texture is left as it was and is never read. If its shader is unusable
     * the pack's clouds are given up on and nothing is bound.
     */
    private static void readPackClouds(PackClouds clouds, int[] textures, int width, int height,
                                       List<Visible> visible) {
        if (packCloudProgram == null) {
            try {
                packCloudProgram = EffectProgram.link("pack_clouds.fsh");
            } catch (RuntimeException e) {
                packCloudsBroken = true;
                LOGGER.error("Shader pack clouds will not hide world effects: their shader is unusable", e);
                return;
            }
        }
        if (packCloudFramebuffer == 0 || width != packCloudWidth || height != packCloudHeight) {
            if (packCloudFramebuffer == 0) {
                packCloudFramebuffer = GL30C.glGenFramebuffers();
                packCloudTexture = GL11C.glGenTextures();
            }
            GL13C.glActiveTexture(GL13C.GL_TEXTURE9);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, packCloudTexture);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RGBA32F, width, height, 0, GL11C.GL_RGBA,
                    GL11C.GL_FLOAT, (ByteBuffer) null);
            GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, packCloudFramebuffer);
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    packCloudTexture, 0);
            if (GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Pack cloud buffer is incomplete");
            }
            packCloudWidth = width;
            packCloudHeight = height;
        }
        bind(9, GL11C.GL_TEXTURE_2D, packCloudTexture);
        // The pixels the effects are drawn on, with the few around them that the half-resolution path reads.
        // A reflection is drawn without clouds in front of it.
        int x0 = width, y0 = height, x1 = 0, y1 = 0;
        for (Visible entry : visible) {
            EffectCulling.ScreenRect rect = entry.rect();
            if (rect == null) continue;
            x0 = Math.min(x0, (int) Math.floor(rect.minX() * width) - PACK_CLOUD_MARGIN);
            y0 = Math.min(y0, (int) Math.floor(rect.minY() * height) - PACK_CLOUD_MARGIN);
            x1 = Math.max(x1, (int) Math.ceil(rect.maxX() * width) + PACK_CLOUD_MARGIN);
            y1 = Math.max(y1, (int) Math.ceil(rect.maxY() * height) + PACK_CLOUD_MARGIN);
        }
        x0 = Math.max(x0, 0);
        y0 = Math.max(y0, 0);
        x1 = Math.min(x1, width);
        y1 = Math.min(y1, height);
        if (x1 <= x0 || y1 <= y0) return;
        GL11C.glViewport(0, 0, width, height);
        GL11C.glDisable(GL11C.GL_BLEND);
        GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
        bind(3, GL11C.GL_TEXTURE_2D, textures[0]);
        bind(4, GL11C.GL_TEXTURE_2D, textures[1] > 0 ? textures[1] : textures[0]);
        // Wynn-Photon gives Photon's second buffer an alpha channel and keeps a distance for effects in it.
        boolean effectDistance = clouds.kind() == PackClouds.Kind.PHOTON && textures[1] > 0
                && GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_ALPHA_SIZE) > 0;
        packCloudProgram.use();
        packCloudProgram.set("uPackFirst", 3);
        packCloudProgram.set("uPackSecond", 4);
        packCloudProgram.set("uKind", clouds.kind().ordinal());
        packCloudProgram.set("uEffectDistance", effectDistance ? 1 : 0);
        packCloudProgram.set("uPackScale", clouds.uvScale(), clouds.distanceScale());
        packCloudProgram.set("uViewSize", (float) width, (float) height);
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, packCloudFramebuffer);
        GL11C.glScissor(x0, y0, x1 - x0, y1 - y0);
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        if (FixtureBurst.wantsClouds()) {
            // For the fixture: the layer as it was just drawn, and the pack's own buffers it was drawn from.
            int[] box = FixtureBurst.cloudBox(width, height);
            int bx = Math.max(x0, box[0]), by = Math.max(y0, box[1]);
            int bw = Math.min(x1, box[2]) - bx, bh = Math.min(y1, box[3]) - by;
            if (bw > 0 && bh > 0) {
                dumpPixels("clouds", packCloudFramebuffer, 0, bx, by, bw, bh);
                for (int i = 0; i < 2; i++) {
                    if (textures[i] > 0) dumpPixels("pack" + i, packCloudFramebuffer, textures[i], bx, by, bw, bh);
                }
            }
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    packCloudTexture, 0);
        }
        GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GL11C.glEnable(GL11C.GL_BLEND);
    }

    /**
     * Fixture runs only: hands a rectangle of {@code framebuffer}'s colour to {@link FixtureBurst#savePixels},
     * after attaching {@code texture} to it when that is not 0. The caller puts the attachment back.
     */
    private static void dumpPixels(String kind, int framebuffer, int texture, int x, int y, int width, int height) {
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        if (texture != 0) {
            GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                    texture, 0);
        }
        java.nio.FloatBuffer pixels = org.lwjgl.BufferUtils.createFloatBuffer(width * height * 4);
        int packBuffer = GL11C.glGetInteger(GL21C.GL_PIXEL_PACK_BUFFER_BINDING);
        GL21C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
        // The game leaves a row length set for reading pixels.
        int rowLength = GL11C.glGetInteger(GL11C.GL_PACK_ROW_LENGTH);
        int skipRows = GL11C.glGetInteger(GL11C.GL_PACK_SKIP_ROWS);
        int skipPixels = GL11C.glGetInteger(GL11C.GL_PACK_SKIP_PIXELS);
        GL11C.glPixelStorei(GL11C.GL_PACK_ROW_LENGTH, 0);
        GL11C.glPixelStorei(GL11C.GL_PACK_SKIP_ROWS, 0);
        GL11C.glPixelStorei(GL11C.GL_PACK_SKIP_PIXELS, 0);
        GL11C.glReadPixels(x, y, width, height, GL11C.GL_RGBA, GL11C.GL_FLOAT, pixels);
        GL11C.glPixelStorei(GL11C.GL_PACK_ROW_LENGTH, rowLength);
        GL11C.glPixelStorei(GL11C.GL_PACK_SKIP_ROWS, skipRows);
        GL11C.glPixelStorei(GL11C.GL_PACK_SKIP_PIXELS, skipPixels);
        GL21C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, packBuffer);
        FixtureBurst.savePixels(Minecraft.getInstance(), kind, x, y, width, height, pixels);
    }

    private static void createLowResolution(int lowWidth, int lowHeight) {
        if (lowFramebuffer == 0) {
            lowFramebuffer = GL30C.glGenFramebuffers();
            lowColor = GL11C.glGenTextures();
            lowDistance = GL11C.glGenTextures();
        }
        GL13C.glActiveTexture(GL13C.GL_TEXTURE3);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, lowColor);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RGBA16F, lowWidth, lowHeight, 0, GL11C.GL_RGBA,
                GL11C.GL_FLOAT, (ByteBuffer) null);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, lowDistance);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R32F, lowWidth, lowHeight, 0, GL11C.GL_RED,
                GL11C.GL_FLOAT, (ByteBuffer) null);
        int bound = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, lowFramebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, lowColor, 0);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT1, GL11C.GL_TEXTURE_2D, lowDistance, 0);
        GL20C.glDrawBuffers(new int[] {GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_COLOR_ATTACHMENT1});
        if (GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Half-resolution effect buffer is incomplete");
        }
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, bound);
        lowSizeX = lowWidth;
        lowSizeY = lowHeight;
    }

    /**
     * Draws an effect's bake into its texture, before the effect is shaded. Called with blending and the scissor
     * off. A bake whose shader is unusable disables the effect, which cannot be drawn without it.
     */
    private static void bake(WorldEffect effect, EffectFrame frame) {
        WorldEffect.Bake bake = effect.bake();
        if (bake == null) return;
        EffectProgram program = program(effect, bake.shader());
        if (program == null) return;
        Baked baked = BAKED.computeIfAbsent(effect.id(), id -> new Baked());
        if (baked.framebuffer == 0 || baked.width != bake.width() || baked.height != bake.height()
                || baked.colour != bake.colour()) {
            createBake(baked, bake.width(), bake.height(), bake.colour());
            baked.slice = -1;
        }
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, baked.framebuffer);
        GL11C.glViewport(0, 0, bake.width(), bake.height());
        program.use();
        program.set("uNoise", 2);
        effect.upload(program, frame);
        boolean sliced = bake.slices() > 1 && baked.slice >= 0;
        if (sliced) {
            int from = bake.height() * baked.slice / bake.slices();
            int to = bake.height() * (baked.slice + 1) / bake.slices();
            GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
            GL11C.glScissor(0, from, bake.width(), to - from);
        }
        GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        if (sliced) GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        baked.slice = bake.slices() > 1 ? (baked.slice + 1) % bake.slices() : -1;
        EffectProfile.mark(effect.id() + " bake");
    }

    private static void createBake(Baked baked, int width, int height, boolean colour) {
        if (baked.framebuffer == 0) {
            baked.framebuffer = GL30C.glGenFramebuffers();
            baked.texture = GL11C.glGenTextures();
        }
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + BAKE_UNIT);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, baked.texture);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        resetUnpack();
        // Full floats: the shader then reads exactly what the bake worked out. Colours need no more than 8 bits.
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, colour ? GL11C.GL_RGBA8 : GL30C.GL_RGBA32F, width, height, 0,
                GL11C.GL_RGBA, colour ? GL11C.GL_UNSIGNED_BYTE : GL11C.GL_FLOAT, (ByteBuffer) null);
        GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, baked.framebuffer);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D,
                baked.texture, 0);
        if (GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER) != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("Effect bake buffer is incomplete");
        }
        baked.width = width;
        baked.height = height;
        baked.colour = colour;
    }

    /**
     * Compiles one of an effect's programs on first use, per shader, as an effect may switch shaders with the
     * config. A shader that fails disables only the effect using it, in the style it failed in.
     */
    private static EffectProgram program(WorldEffect effect, String shader) {
        EffectProgram program = PROGRAMS.get(shader);
        if (program != null) return program;
        try {
            program = EffectProgram.link(shader);
            PROGRAMS.put(shader, program);
            LOGGER.info("World effect '{}' compiled and linked ({})", effect.id(), shader);
            return program;
        } catch (RuntimeException e) {
            BROKEN.add(effect.shader());
            LOGGER.error("World effect '{}' disabled: its shader {} is unusable", effect.id(), shader, e);
            return null;
        }
    }

    /**
     * Loads an effect's terrain map on first use. A map that cannot be read disables only the effects using it.
     */
    private static int terrainMap(WorldEffect effect) {
        String name = effect.terrainMap();
        Integer known = TERRAIN_MAPS.get(name);
        if (known != null) return known;
        int texture = 0;
        ByteBuffer file = null;
        try (InputStream in = WorldEffects.class.getResourceAsStream(TEXTURES + name);
             MemoryStack stack = MemoryStack.stackPush()) {
            if (in == null) throw new IOException("missing");
            byte[] bytes = in.readAllBytes();
            file = MemoryUtil.memAlloc(bytes.length).put(bytes).flip();
            IntBuffer width = stack.mallocInt(1);
            IntBuffer height = stack.mallocInt(1);
            ByteBuffer pixels = STBImage.stbi_load_from_memory(file, width, height, stack.mallocInt(1), 4);
            if (pixels == null) throw new IOException(STBImage.stbi_failure_reason());
            texture = GL11C.glGenTextures();
            GL13C.glActiveTexture(GL13C.GL_TEXTURE14);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            resetUnpack();
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, width.get(0), height.get(0), 0,
                    GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels);
            STBImage.stbi_image_free(pixels);
            LOGGER.info("World effect '{}' loaded its terrain map {} ({} x {})", effect.id(), name, width.get(0),
                    height.get(0));
        } catch (IOException e) {
            LOGGER.error("World effect '{}' disabled: its terrain map {} is unusable", effect.id(), name, e);
        } finally {
            if (file != null) MemoryUtil.memFree(file);
        }
        TERRAIN_MAPS.put(name, texture);
        return texture;
    }

    private static void logState(String state) {
        if (state.equals(loggedState)) return;
        loggedState = state;
        LOGGER.info("World effects: {}", state);
    }

    private static void bind(int unit, int target, int texture) {
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
        GL11C.glBindTexture(target, texture);
        GL33C.glBindSampler(unit, sampler);
    }

    private static void create() {
        GlState saved = GlState.capture();
        try {
            vertexArray = GL30C.glGenVertexArrays();
            framebuffer = GL30C.glGenFramebuffers();
            // Depth textures are read texel-exact, the noise smoothly and repeating; a sampler object keeps
            // this independent of whatever filtering the textures' owners set.
            sampler = GL33C.glGenSamplers();
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_REPEAT);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_WRAP_T, GL11C.GL_REPEAT);
            GL33C.glSamplerParameteri(sampler, GL12C.GL_TEXTURE_WRAP_R, GL11C.GL_REPEAT);
            GL33C.glSamplerParameteri(sampler, GL14C.GL_TEXTURE_COMPARE_MODE, GL11C.GL_NONE);
            noiseTexture = createNoise();
            fogTable = GL11C.glGenTextures();
            GL13C.glActiveTexture(GL13C.GL_TEXTURE10);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, fogTable);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            resetUnpack();
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RG32F, FogTable.WIDTH, FogTable.HEIGHT, 0, GL30C.GL_RG,
                    GL11C.GL_FLOAT, new float[FogTable.WIDTH * FogTable.HEIGHT * 2]);
            created = true;
        } finally {
            saved.restore();
        }
    }

    private static int createNoise() {
        ByteBuffer pixels = MemoryUtil.memAlloc(NOISE_SIZE * NOISE_SIZE * NOISE_SIZE);
        try {
            byte[] values = new byte[pixels.capacity()];
            new Random(0x57594E4EL).nextBytes(values);
            pixels.put(values).flip();
            int texture = GL11C.glGenTextures();
            GL13C.glActiveTexture(GL13C.GL_TEXTURE2);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
            resetUnpack();
            GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL30C.GL_R8, NOISE_SIZE, NOISE_SIZE, NOISE_SIZE, 0,
                    GL11C.GL_RED, GL11C.GL_UNSIGNED_BYTE, pixels);
            return texture;
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    /**
     * The GL state this pass touches. Minecraft and the LOD mods cache GL state, so everything is read
     * back from the driver and put back exactly, leaving their caches valid.
     */
    private record GlState(int drawFramebuffer, int readFramebuffer, int program, int vertexArray, int activeTexture,
                           int[] textures, int[] samplers, int[] viewport, int[] scissorBox, boolean blend,
                           boolean depthTest, boolean cull, boolean scissor, boolean stencil, boolean depthMask,
                           boolean[] colorMask, int[] blendFunc, int[] blendEquation, int unpackBuffer,
                           int[] pixelStore) {
        private static final int[] TARGETS = {GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_3D,
                GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D,
                GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D,
                GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D,
                GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_2D};
        private static final int[] BINDINGS = {GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D,
                GL12C.GL_TEXTURE_BINDING_3D, GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D,
                GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D,
                GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D,
                GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D,
                GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D, GL11C.GL_TEXTURE_BINDING_2D};
        private static final int[] PIXEL_STORE = {GL11C.GL_UNPACK_ALIGNMENT, GL11C.GL_UNPACK_ROW_LENGTH,
                GL11C.GL_UNPACK_SKIP_PIXELS, GL11C.GL_UNPACK_SKIP_ROWS, GL12C.GL_UNPACK_IMAGE_HEIGHT,
                GL12C.GL_UNPACK_SKIP_IMAGES};

        static GlState capture() {
            int active = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
            int[] textures = new int[TARGETS.length];
            int[] samplers = new int[TARGETS.length];
            for (int unit = 0; unit < TARGETS.length; unit++) {
                GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
                textures[unit] = GL11C.glGetInteger(BINDINGS[unit]);
                samplers[unit] = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
            }
            GL13C.glActiveTexture(active);
            int[] viewport = new int[4];
            GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, viewport);
            int[] scissorBox = new int[4];
            GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, scissorBox);
            boolean[] colorMask = new boolean[4];
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer mask = stack.malloc(4);
                GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, mask);
                for (int i = 0; i < 4; i++) colorMask[i] = mask.get(i) != 0;
            }
            int[] pixelStore = new int[PIXEL_STORE.length];
            for (int i = 0; i < PIXEL_STORE.length; i++) pixelStore[i] = GL11C.glGetInteger(PIXEL_STORE[i]);
            return new GlState(GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING),
                    GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING),
                    GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM), GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING),
                    active, textures, samplers, viewport, scissorBox, GL11C.glIsEnabled(GL11C.GL_BLEND),
                    GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST), GL11C.glIsEnabled(GL11C.GL_CULL_FACE),
                    GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST), GL11C.glIsEnabled(GL11C.GL_STENCIL_TEST),
                    GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK), colorMask,
                    new int[] {GL11C.glGetInteger(GL14C.GL_BLEND_SRC_RGB), GL11C.glGetInteger(GL14C.GL_BLEND_DST_RGB),
                            GL11C.glGetInteger(GL14C.GL_BLEND_SRC_ALPHA), GL11C.glGetInteger(GL14C.GL_BLEND_DST_ALPHA)},
                    new int[] {GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_RGB),
                            GL11C.glGetInteger(GL20C.GL_BLEND_EQUATION_ALPHA)},
                    GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING), pixelStore);
        }

        void restore() {
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, readFramebuffer);
            GL20C.glUseProgram(program);
            GL30C.glBindVertexArray(vertexArray);
            for (int unit = 0; unit < TARGETS.length; unit++) {
                GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
                GL11C.glBindTexture(TARGETS[unit], textures[unit]);
                GL33C.glBindSampler(unit, samplers[unit]);
            }
            GL13C.glActiveTexture(activeTexture);
            GL11C.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            GL11C.glScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3]);
            toggle(GL11C.GL_BLEND, blend);
            toggle(GL11C.GL_DEPTH_TEST, depthTest);
            toggle(GL11C.GL_CULL_FACE, cull);
            toggle(GL11C.GL_SCISSOR_TEST, scissor);
            toggle(GL11C.GL_STENCIL_TEST, stencil);
            GL11C.glDepthMask(depthMask);
            GL11C.glColorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
            GL14C.glBlendFuncSeparate(blendFunc[0], blendFunc[1], blendFunc[2], blendFunc[3]);
            GL20C.glBlendEquationSeparate(blendEquation[0], blendEquation[1]);
            GL21C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            for (int i = 0; i < PIXEL_STORE.length; i++) GL11C.glPixelStorei(PIXEL_STORE[i], pixelStore[i]);
        }

        private static void toggle(int capability, boolean enabled) {
            if (enabled) GL11C.glEnable(capability);
            else GL11C.glDisable(capability);
        }
    }
}
