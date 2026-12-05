package me.jamino.wynndhrangelimiter.effects;

/**
 * The fog a shader pack or a LOD mod puts over distant terrain, worked out from its own settings instead of
 * measured from the image. Implementations are value types: two models with the same settings are equal,
 * which is what lets {@link FogTable} skip rebuilding.
 */
public interface FogModel {
    /**
     * What a model may read about the frame. Values are rounded on creation so that standing still, or a
     * slowly moving sun, does not make every frame a new environment.
     *
     * @param cameraY           world height of the camera
     * @param rain              0..1
     * @param sunX              cosine of the sun's angle along its path: positive in the morning
     * @param sunY              sine of the sun's elevation: positive by day
     * @param backend           the LOD mod drawing this frame, or null
     * @param lodRenderDistance blocks, as that mod reports it to shader packs; 0 without one
     */
    record Env(float cameraY, float rain, float sunX, float sunY, LodDepth.Backend backend,
               float lodRenderDistance) {
        public static Env of(double cameraY, float rain, long timeOfDay, LodDepth.Backend backend,
                             float lodRenderDistance) {
            double angle = Math.floorMod(timeOfDay, 24000L) / 24000.0 * Math.PI * 2;
            return new Env(Math.round(cameraY * 2) / 2f, Math.round(Math.max(0, Math.min(1, rain)) * 100) / 100f,
                    Math.round(Math.cos(angle) * 200) / 200f, Math.round(Math.sin(angle) * 200) / 200f,
                    backend, lodRenderDistance);
        }
    }

    /** For the log: whose fog this is. */
    String name();

    /**
     * The fog between the camera and a point {@code along} blocks away over the ground, at world height
     * {@code y}. {@code out[0]} is the share of an effect there that is replaced by the fog's colour,
     * {@code out[1]} the share that fades into whatever is behind it, as terrain does into the sky at the
     * LOD border.
     */
    void sample(Env env, double along, double y, float[] out);

    /** The fog's colour as it appears on screen, when the model knows it; null to take it from the image. */
    default float[] colour() { return null; }

    /**
     * For a shader pack whose cloud buffers are understood: where they are and how to read them this
     * frame. Null for anything else.
     *
     * @param viewDistance the vanilla render distance in blocks
     */
    default PackClouds clouds(Env env, float viewDistance) { return null; }

    /**
     * For a shader pack that resolves the distance to its scene over frames, as its anti-aliasing resolves its
     * image: the index of the colour buffer ({@code colortexN}) it may keep that in, -1 for anything else. A
     * pack is only taken to keep it when the buffer is there in the format of
     * {@link WorldEffects#RESOLVED_DISTANCE_FORMAT} (see {@code sceneEdge()} in {@code scene.glsl}).
     */
    default int resolvedDistanceBuffer() { return -1; }

    /**
     * For a shader pack that keeps a light card: the index of the colour buffer ({@code colortexN}) it may keep
     * it in, -1 for anything else. The card holds what the pack's light makes of a white, matt surface in its
     * finished image, across by the share of its sun's or moon's light and up by the share of its sky's (see
     * {@code lightCard()} in {@code scene.glsl}). A pack is only taken to keep one when the buffer is there
     * with the size and format of {@link WorldEffects#LIGHT_CARD_FORMAT}.
     */
    default int lightCardBuffer() { return -1; }

    /**
     * True when the model only knows part of the fog, so the fog probe's measurement of the image is still
     * applied on top (an unrecognised shader pack).
     */
    default boolean measured() { return false; }
}
