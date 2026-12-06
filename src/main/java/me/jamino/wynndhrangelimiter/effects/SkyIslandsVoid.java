package me.jamino.wynndhrangelimiter.effects;

import java.util.List;

/**
 * The void under the Sky Islands: a pixel-art night sky seen from above, of nebulae, cloud banks and islands in
 * layers at their own depths. Placement and timing rules; the look is in the shaders.
 */
public final class SkyIslandsVoid implements WorldEffect {
    public static final String ID = "sky_islands_void";

    /**
     * The area's terrain map, {@code scripts/mask_tool.py reduce} of {@code masks/sky_islands.wvmask}. This
     * effect does not read it; the updrafts and motes do.
     */
    public static final String MAP = "sky_islands.png";
    public static final int MAP_MIN_X = 704;
    public static final int MAP_MIN_Z = -5008;
    public static final int MAP_SIZE_X = 832;
    public static final int MAP_SIZE_Z = 640;

    /**
     * The void is larger than the map: it runs on south between the islands towards the Raiders' bases, east
     * past the coast to where the world ends, and there is a separate piece of it under the Colossus, west of
     * the map's south-west corner. This effect does not need the map, so its box takes all of that in, with
     * room to fade out where no land hides its edge.
     */
    public static final int MIN_X = 560;
    public static final int MAX_X = 1808;
    public static final int NORTH_Z = -5056;
    public static final int SOUTH_Z = -4192;

    /**
     * The world there ends at y 0 and the longest spikes reach down to y 1. The void is a floor below the world,
     * where nothing can be in front of it, with the layers of its sky further down still; the box only needs to
     * hold that floor.
     */
    public static final double ABYSS_Y = -40;
    public static final double TOP_Y = 1;

    /** Blocks from the box, along the ground, beyond which the void is not drawn. */
    public static final double REACH = 640;

    /** Blocks inside the box over which things fade out towards its sides. */
    public static final double EDGE = 96;

    /**
     * Blocks past the box the floor runs on for a camera inside it. Seen from low down, a ray near the horizon
     * leaves through a side of the box long before it meets the floor; this far out the floor closes the view to
     * the horizon, and what is left is under a pixel to a few.
     */
    public static final double SKIRT = 32000;

    /**
     * Blocks per repeat of the deepest layers of the sky (the others repeat in a part of it), and the ticks after
     * which the moving patterns repeat.
     */
    public static final double NOISE_PERIOD = 8192;
    public static final long CYCLE_TICKS = 32000;

    /** The same for the cloud banks, which drift more slowly. */
    public static final long CLOUD_CYCLE_TICKS = 4 * CYCLE_TICKS;

    /**
     * Layers of the sky (deep sky, veil, far and near banks) and pixels of the art per repeat of each, each way.
     * The bake holds one more layer: how thick the three levels of islands between them are.
     */
    public static final int LAYERS = 4;
    public static final int TEXELS = 1024;

    /**
     * Shares of the bake drawn in turn, one a frame: the art swirls so slowly that a texel brought up to date every
     * eighth frame does not show it.
     */
    public static final int SLICES = 8;

    /**
     * The sky's pixel art, its layers stacked, drawn an eighth at a time so that a pixel of the screen reads a
     * few texels per layer instead of working the art out itself. Colours only, at 8 bits: 20 MB.
     */
    public static final Bake SKY = new Bake("sky_islands_void_bake.fsh", TEXELS, TEXELS * (LAYERS + 1), true, SLICES);

    /**
     * The square clouds floating over the void, a pass of their own ({@link SkyIslandsVoidClouds}): off, they are
     * neither drawn nor baked. The cloud banks are part of the void's sky and are always drawn.
     */
    public static final EffectOption.Toggle CLOUDS = new EffectOption.Toggle("clouds", "Clouds",
            "The clumps of square cloud floating over the void, after the clouds that launch you between the "
                    + "islands. Off: the night sky, its cloud banks and the floating islands are still drawn");

    private static final Bounds BOUNDS = new Bounds(MIN_X, ABYSS_Y, NORTH_Z, MAX_X, TOP_Y, SOUTH_Z);

    @Override public String id() { return ID; }
    @Override public String name() { return "Void"; }
    @Override public String description() { return "A pixel-art night sky of nebulae, cloud banks and floating islands under the Sky Islands"; }
    @Override public String shader() { return "sky_islands_void.fsh"; }
    @Override public List<EffectOption> options() { return List.of(CLOUDS); }
    /** Half resolution would blur the edges of the art's pixels, and a pixel costs one texel per layer anyway. */
    @Override public boolean halfResolution() { return false; }
    @Override public Bake bake() { return SKY; }
    @Override public double anchorX() { return (MIN_X + MAX_X) / 2.0; }
    @Override public double anchorZ() { return (NORTH_Z + SOUTH_Z) / 2.0; }
    @Override public Bounds bounds() { return BOUNDS; }
    /** The void lies under the land, with no water it could be mirrored in. */
    @Override public boolean reflects() { return false; }

    /** The void lies below the rim of the land around it and cannot be seen from much further away. */
    @Override public double maxViewDistance() { return REACH; }

    /** From the box, not its middle: the box is wider than the void can be seen from. */
    @Override public boolean inRange(double x, double y, double z) {
        return BOUNDS.groundDistance(x, z) <= REACH;
    }

    /** From inside the box the floor runs on towards the horizon, past the box's sides. */
    @Override public Bounds viewBounds(double x, double y, double z) {
        double push = SKIRT * skirt(x, z);
        return push <= 0 ? BOUNDS : new Bounds(MIN_X - push, ABYSS_Y, NORTH_Z - push, MAX_X + push, TOP_Y, SOUTH_Z + push);
    }

    /**
     * How much of the skirt shows from a camera at x, z: none from outside the box, all of it from further
     * inside than {@link #EDGE}, so it comes and goes without a jump as the camera crosses a side.
     */
    public static float skirt(double x, double z) {
        double inside = Math.min(Math.min(x - MIN_X, MAX_X - x), Math.min(z - NORTH_Z, SOUTH_Z - z));
        double t = Math.max(0, Math.min(1, inside / EDGE));
        return (float) (t * t * (3 - 2 * t));
    }

    @Override
    public void upload(EffectProgram program, EffectFrame frame) {
        SmokePlume.Lighting light = SmokePlume.lighting(frame);
        program.set("uSkyMatch", frame.packLighting() ? 1f : 0f);
        program.set("uLevels", (float) (ABYSS_Y - frame.cameraY()), 0, 0);
        program.set("uAreaMin", (float) (MIN_X - frame.cameraX()), (float) (NORTH_Z - frame.cameraZ()));
        program.set("uAreaMax", (float) (MAX_X - frame.cameraX()), (float) (SOUTH_Z - frame.cameraZ()));
        program.set("uSkirt", skirt(frame.cameraX(), frame.cameraZ()));
        program.set("uNoiseOrigin", wrap(frame.cameraX()), wrap(frame.cameraZ()));
        program.set("uPhase", phase(frame.worldTime(), frame.tickProgress()));
        program.set("uCloudPhase", cloudPhase(frame.worldTime(), frame.tickProgress()));
        program.set("uGlow", Math.max(0, Math.min(1, light.glow())));
    }

    /**
     * A world coordinate within one repeat of the deepest layers, so the patterns stay fixed to the world while
     * the shader works with small numbers.
     */
    public static float wrap(double coordinate) {
        return (float) (coordinate - Math.floor(coordinate / NOISE_PERIOD) * NOISE_PERIOD);
    }

    /**
     * Phase of the moving patterns, 0..1. The shader moves each pattern by a whole multiple of it, so the
     * wrap from 1 to 0 is invisible.
     */
    public static float phase(long worldTime, float tickProgress) {
        return (float) ((Math.floorMod(worldTime, CYCLE_TICKS) + tickProgress) / CYCLE_TICKS);
    }

    /** Phase of the cloud banks' drift and change, 0..1, used the same way. */
    public static float cloudPhase(long worldTime, float tickProgress) {
        return (float) ((Math.floorMod(worldTime, CLOUD_CYCLE_TICKS) + tickProgress) / CLOUD_CYCLE_TICKS);
    }
}
