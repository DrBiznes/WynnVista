package me.jamino.wynndhrangelimiter.effects;

import java.util.List;

/**
 * One world effect: a fragment shader ray-marched over the finished world image, plus the rules that decide
 * where it exists. Register implementations in {@link EffectAreas}; each gets its own switch on its area's
 * config tab, followed by its {@link #options()}.
 */
public interface WorldEffect {
    /** Stable key used in the config file. */
    String id();

    /** Label and tooltip of this effect's config toggle. */
    String name();

    String description();

    /**
     * This effect's settings beyond on/off: parts of it that can be left out and choices of how it is drawn.
     * Their values are read with {@code ModConfig.effectToggle} and {@code ModConfig.effectChoice}.
     */
    default List<EffectOption> options() { return List.of(); }

    /**
     * Whether the effect has its own switch on its area's config tab; false for a pass that belongs to another
     * effect and is switched by that one's options.
     */
    default boolean listed() { return true; }

    /** Whether the effect has anything to draw with its options as they are; false skips it altogether. */
    default boolean hasContent() { return true; }

    /**
     * Whether anything of the effect is drawn in this frame: asked once a frame of every effect that is in
     * range and in view, before any GL call for it. An effect that fades itself out, as the Mistwoods mist
     * does inside its biome's fog, says no once it has gone, and costs nothing while it is.
     */
    default boolean shown(EffectFrame frame) { return true; }

    /** Fragment shader file under {@code assets/wynnvista/shaders/effects/}; may change with the config. */
    String shader();

    /** Whether the effect may be marched at half resolution and upsampled when it covers much of the view. */
    default boolean halfResolution() { return true; }

    /**
     * The power to which the near surface's share of an edge pixel is raised under a shader pack that tells the
     * shares ({@code sceneEdge()} in {@code scene.glsl}): 1, the share as the image shows it, or below 1 for a
     * light effect that would otherwise lie over thin plants in front of it as a pale veil. It was 2 for every
     * other effect, against a light rim around terrain in front of a dark one, until edge pixels were taken
     * apart ({@code edgeOnImage()}), which leaves no rim.
     */
    default float edgeSharePower() { return 1; }

    /**
     * Terrain map this effect reads as {@code uTerrainMap}: a PNG under
     * {@code assets/wynnvista/textures/effects/}, one texel per block column; null for none.
     */
    default String terrainMap() { return null; }

    /**
     * A texture the effect's shader reads as {@code uBake}, drawn once a frame before the effect while it is in
     * view: work that is the same for every pixel's ray, done once. Null for none; may change with the config.
     */
    default Bake bake() { return null; }

    /**
     * Whether the effect is mirrored in a shader pack's water. Its shader must then start its ray with
     * {@code beginRay()} and march from {@code rayOrigin}.
     */
    default boolean reflects() { return true; }

    /**
     * Block the effect stands on. It is shown exactly where LOD terrain at this block is shown, so it is
     * culled with the region mask.
     */
    double anchorX();

    double anchorZ();

    /** World-space box containing everything the effect can draw; used for frustum culling and the scissor. */
    Bounds bounds();

    /**
     * The box the effect is clipped to and culled by from this camera position, for an effect that reaches
     * further from some places than its {@link #bounds()}; the fog table still covers only those.
     */
    default Bounds viewBounds(double x, double y, double z) { return bounds(); }

    /** Horizontal distance from the anchor beyond which the effect is not drawn. */
    double maxViewDistance();

    /**
     * Whether the effect can be in view from a camera position at all. An effect spread over an area
     * measures from its box instead of its anchor.
     */
    default boolean inRange(double x, double y, double z) {
        return Math.hypot(anchorX() - x, anchorZ() - z) <= maxViewDistance();
    }

    /** Sets this effect's own uniforms. The scene, depth and quality uniforms are already set. */
    void upload(EffectProgram program, EffectFrame frame);

    /**
     * A bake: a fragment shader under {@code assets/wynnvista/shaders/effects/} drawn over an RGBA texture of the
     * given size, of full floats, or of 8 bits a channel with {@code colour} for one that holds only colours. It
     * gets the noise texture as {@code uNoise} and the effect's own uniforms from {@link #upload}, but none of
     * the scene's. With {@code slices} above 1 only that share of its rows is drawn each frame, in turn, for a bake
     * that changes too slowly for that to be seen; the whole of it is drawn the first time.
     */
    record Bake(String shader, int width, int height, boolean colour, int slices) {
        public Bake(String shader, int width, int height) {
            this(shader, width, height, false, 1);
        }
    }

    record Bounds(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        /** Blocks from a position to the box; 0 inside it. */
        public double distance(double x, double y, double z) {
            return Math.hypot(groundDistance(x, z), Math.max(0, Math.max(minY - y, y - maxY)));
        }

        /** The same along the ground only: 0 anywhere above or below the box. */
        public double groundDistance(double x, double z) {
            return Math.hypot(Math.max(0, Math.max(minX - x, x - maxX)), Math.max(0, Math.max(minZ - z, z - maxZ)));
        }
    }
}
