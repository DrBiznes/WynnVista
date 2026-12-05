package me.jamino.wynndhrangelimiter.effects;

/**
 * The fog WynnIris lays over the finished image of a shader pack while the camera is in the Mist Woods
 * ({@code WynncraftBiomeFogRenderer}, WynnIris 1.2.2): every pixel is mixed towards one colour by
 * {@code clamp((depth - start) / (end - start)) * strength}, the sky by {@code strength}. To that pass the
 * sky is every pixel with nothing in the vanilla depth buffer, so LOD terrain is fogged in full as well,
 * however long the biome's fog is. It runs before the effects are drawn, so they repeat it on themselves
 * ({@code biomeFog()} in {@code scene.glsl}).
 *
 * @param start        blocks in front of the camera, along its view axis, at which the fog begins
 * @param inverseDepth 1 / the blocks over which it then reaches its full strength
 * @param strength     share of a pixel at or past its end that is the fog's colour, 0..1
 * @param reach        blocks in front of the camera past which nothing is in the vanilla depth buffer, and
 *                     the fog is at its full strength whatever its end
 */
public record BiomeFog(float start, float inverseDepth, float strength, float reach,
                       float red, float green, float blue) {
    /** The share of {@link #reach} from which the fog rises to its full strength there. */
    public static final float REACH_FROM = 0.8f;

    /** WynnIris draws nothing below this opacity or density. */
    private static final float LEAST = 0.001f;
    private static final float MIN_LUMA = 0.12f;

    /**
     * The fog of a frame from what WynnIris hands its pass, or null when it draws none.
     *
     * @param start          the biome's fog start and end distance, in blocks
     * @param minDistance    WynnIris' "minimum distance" setting: the fog ends no nearer than this; 0 for none
     * @param densityPercent its "density" setting, 0..100
     * @param opacity        how far the fog has faded in since the camera entered the biome, 0..1
     * @param fog            the game's fog colour of the frame
     * @param untinted       the biome's own fog colour at that brightness, without the sun's tint
     * @param untintedShare  how much of the second replaces the first, 0..1
     * @param viewDistance   the vanilla render distance in blocks
     */
    public static BiomeFog of(float start, float end, int minDistance, int densityPercent, float opacity,
                              float[] fog, float[] untinted, float untintedShare, float viewDistance) {
        if (minDistance > 0 && minDistance > end) {
            float depth = Math.max(1, end - start);
            end = minDistance;
            start = end - depth;
        }
        float density = (float) (1 - Math.pow(1 - Math.max(0, Math.min(1, densityPercent / 100f)), 1.5));
        if (!(opacity > LEAST) || !(density > LEAST)) return null;

        float share = untintedShare > LEAST ? Math.min(1, untintedShare) : 0;
        float[] colour = new float[3];
        for (int i = 0; i < 3; i++) colour[i] = fog[i] + (untinted[i] - fog[i]) * share;
        // Dense fog is never darker than this, so that it is mist at night and not blackness.
        float luma = 0.2126f * colour[0] + 0.7152f * colour[1] + 0.0722f * colour[2];
        if (luma <= LEAST) {
            colour = new float[] {0.08f, 0.10f, 0.08f};
        } else if (luma < MIN_LUMA) {
            for (int i = 0; i < 3; i++) colour[i] *= MIN_LUMA / luma;
        }
        float depth = end - start;
        // Without a depth the fog is full from its start on.
        return new BiomeFog(start, depth > LEAST ? 1 / depth : 1.0e6f, Math.min(1, density * opacity),
                Math.max(1, viewDistance), stored(colour[0]), stored(colour[1]), stored(colour[2]));
    }

    /**
     * A colour as the image holds it, in 8 bits. An effect in full fog is then exactly the colour of the
     * fogged sky around it, and not a shade off where the two were rounded differently.
     */
    private static float stored(float value) {
        return Math.round(Math.max(0, Math.min(1, value)) * 255) / 255f;
    }

    /** From this share on, something is the fog's colour to within what the image can show. */
    public static final float WHOLE = 0.999f;

    /** Whether something whose nearest part is {@code depth} blocks in front of the camera is all fog. */
    public boolean hides(double depth) {
        return at(depth) >= WHOLE;
    }

    /** Share of something {@code depth} blocks in front of the camera that is the fog's colour. */
    public float at(double depth) {
        double ramp = Math.max(0, Math.min(1, (depth - start) * inverseDepth));
        // Vanilla terrain ends, and LOD terrain takes over, somewhere in the last part of the render distance.
        double t = Math.max(0, Math.min(1, (depth / reach - REACH_FROM) / (1 - REACH_FROM)));
        return (float) Math.max(ramp, t * t * (3 - 2 * t)) * strength;
    }
}
