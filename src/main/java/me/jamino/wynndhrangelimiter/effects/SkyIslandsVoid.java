package me.jamino.wynndhrangelimiter.effects;

import me.jamino.wynndhrangelimiter.ModConfig;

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

    /** The layer of the bake that holds the islands, after the layers of the sky. */
    public static final int ISLE_LAYER = LAYERS;

    /**
     * The sky's pixel art, its layers stacked, drawn an eighth at a time so that a pixel of the screen reads a
     * few texels per layer instead of working the art out itself. Colours only, at 8 bits: 20 MB with every part
     * on. A layer whose part is switched off is not in it at all ({@link #sky}).
     */
    public static final Bake SKY = new Bake("sky_islands_void_bake.fsh", TEXELS, TEXELS * (LAYERS + 1), true, SLICES);

    /** The parts of the void that can be switched off, as bits of {@link #parts()}. */
    public static final int GAS_ON = 1;
    public static final int STARS_ON = 2;
    public static final int VEIL_ON = 4;
    public static final int BANKS_ON = 8;
    public static final int ISLANDS_ON = 16;
    public static final int ALL_ON = GAS_ON | STARS_ON | VEIL_ON | BANKS_ON | ISLANDS_ON;

    /*
     * The parts of the void. Each one that is off is left out of the bake as well as the picture: the veil, the
     * banks and the islands have layers of the bake of their own, which are then not drawn or kept, and the gas and
     * the stars are skipped in the bake of the deep sky.
     */
    public static final EffectOption.Toggle GAS = new EffectOption.Toggle("gas", "Gas",
            "The nebula's bands of glowing gas in the deep sky, and the bright threads winding through them. "
                    + "Off: the dark field under the gas still shows");
    public static final EffectOption.Toggle STARS = new EffectOption.Toggle("stars", "Stars",
            "The bright stars and the spiral galaxy deep in the void");
    public static final EffectOption.Toggle VEIL = new EffectOption.Toggle("veil", "Veil",
            "The pale wisps of gas drifting between the deep sky and the floating islands");
    public static final EffectOption.Toggle BANKS = new EffectOption.Toggle("banks", "Cloud Banks",
            "The purple and pink banks of cloud drifting over the floating islands");
    public static final EffectOption.Toggle ISLANDS = new EffectOption.Toggle("islands", "Floating Islands",
            "The three levels of dark islands floating in the void");

    /**
     * The square clouds floating over the void, a pass of their own ({@link SkyIslandsVoidClouds}): off, they are
     * neither drawn nor baked.
     */
    public static final EffectOption.Toggle CLOUDS = new EffectOption.Toggle("clouds", "Square Clouds",
            "The clumps of square cloud floating over the void, after the clouds that launch you between the "
                    + "islands. Off: the rest of the void is still drawn");

    /** The bake for each number of its layers that is in use, from 1 to {@code LAYERS + 1}. */
    private static final Bake[] SKIES = new Bake[LAYERS + 2];

    static {
        SKIES[LAYERS + 1] = SKY;
    }

    private static final Bounds BOUNDS = new Bounds(MIN_X, ABYSS_Y, NORTH_Z, MAX_X, TOP_Y, SOUTH_Z);

    @Override public String id() { return ID; }
    @Override public String name() { return "Void"; }
    @Override public String description() { return "A pixel-art night sky of nebulae, cloud banks and floating islands under the Sky Islands"; }
    @Override public String shader() { return "sky_islands_void.fsh"; }
    @Override public List<EffectOption> options() { return List.of(GAS, STARS, VEIL, BANKS, ISLANDS, CLOUDS); }
    /** Half resolution would blur the edges of the art's pixels, and a pixel costs one texel per layer anyway. */
    @Override public boolean halfResolution() { return false; }
    @Override public Bake bake() { return sky(parts()); }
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

    /** The parts switched on in the config, as the bits {@link #GAS_ON} and so on. */
    public static int parts() {
        int parts = 0;
        if (ModConfig.effectToggle(ID, GAS)) parts |= GAS_ON;
        if (ModConfig.effectToggle(ID, STARS)) parts |= STARS_ON;
        if (ModConfig.effectToggle(ID, VEIL)) parts |= VEIL_ON;
        if (ModConfig.effectToggle(ID, BANKS)) parts |= BANKS_ON;
        if (ModConfig.effectToggle(ID, ISLANDS)) parts |= ISLANDS_ON;
        return parts;
    }

    /**
     * Whether a layer of the bake is in use with these parts: the deep sky always, the veil, the two layers of
     * banks and the islands ({@link #ISLE_LAYER}) with their switches.
     */
    public static boolean layerOn(int layer, int parts) {
        return switch (layer) {
            case 0 -> true;
            case 1 -> (parts & VEIL_ON) != 0;
            case 2, 3 -> (parts & BANKS_ON) != 0;
            default -> (parts & ISLANDS_ON) != 0;
        };
    }

    /**
     * Which band of the bake, from the bottom, holds a layer with these parts: the layers in use are stacked in
     * order with no gap. -1 for a layer that is not in use.
     */
    public static int row(int layer, int parts) {
        if (!layerOn(layer, parts)) return -1;
        int row = 0;
        for (int below = 0; below < layer; below++) {
            if (layerOn(below, parts)) row++;
        }
        return row;
    }

    /** The bake for these parts: a band for each layer in use, and no more. */
    public static Bake sky(int parts) {
        int bands = 0;
        for (int layer = 0; layer <= ISLE_LAYER; layer++) {
            if (layerOn(layer, parts)) bands++;
        }
        Bake sky = SKIES[bands];
        if (sky == null) {
            sky = new Bake(SKY.shader(), TEXELS, TEXELS * bands, true, SLICES);
            SKIES[bands] = sky;
        }
        return sky;
    }

    @Override
    public void upload(EffectProgram program, EffectFrame frame) {
        int parts = parts();
        program.set("uRows", row(1, parts), row(2, parts), row(3, parts), row(ISLE_LAYER, parts));
        program.set("uGas", (parts & GAS_ON) != 0 ? 1f : 0f);
        program.set("uStars", (parts & STARS_ON) != 0 ? 1f : 0f);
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
