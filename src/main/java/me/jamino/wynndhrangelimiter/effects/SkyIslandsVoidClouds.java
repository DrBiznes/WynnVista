package me.jamino.wynndhrangelimiter.effects;

import me.jamino.wynndhrangelimiter.ModConfig;

/**
 * The square clouds over the Sky Islands void: clumps of a few large cuboids each, after the clouds that launch
 * the player between the islands, floating around the lowest spikes. A pass of their own, drawn just after the
 * void, which has its own noise, repeat and bake. It has no switch of its own: the void's
 * {@link SkyIslandsVoid#CLOUDS} option turns it on and off, and with it off the cover is not baked either.
 */
public final class SkyIslandsVoidClouds implements WorldEffect {
    public static final String ID = "sky_islands_void_clouds";

    /**
     * The world there ends at y 0 and the longest spikes reach down to y 1. The lowest layer of cuboids has its top
     * among the lowest spikes; no cuboid reaches above y 20.
     */
    public static final double CLOUD_Y = 4;
    public static final double BOTTOM_Y = 0;
    public static final double TOP_Y = 24;

    /** Blocks per repeat of the clouds' noise. */
    public static final double NOISE_PERIOD = 2048;

    /**
     * Columns, each way, of the two lattices the cuboids sit in, per repeat of the noise: one every 8 blocks
     * ({@code PUFF} in {@code sky_islands_void_clouds_lattice.glsl}).
     */
    public static final int COLUMNS = (int) (NOISE_PERIOD / 8);

    /** The cloud cover of every column of both lattices, worked out once a frame. */
    public static final Bake COVER = new Bake("sky_islands_void_clouds_bake.fsh", COLUMNS, COLUMNS);

    private static final Bounds BOUNDS = new Bounds(SkyIslandsVoid.MIN_X, BOTTOM_Y, SkyIslandsVoid.NORTH_Z,
            SkyIslandsVoid.MAX_X, TOP_Y, SkyIslandsVoid.SOUTH_Z);

    @Override public String id() { return ID; }
    @Override public String name() { return "Void Clouds"; }
    @Override public String description() { return "Clumps of square cloud floating over the Sky Islands void"; }
    @Override public boolean listed() { return false; }
    /** Drawn with the void and while its clouds are on. */
    @Override public boolean hasContent() {
        return ModConfig.effectEnabled(SkyIslandsVoid.ID) && ModConfig.effectToggle(SkyIslandsVoid.ID, SkyIslandsVoid.CLOUDS);
    }
    @Override public String shader() { return "sky_islands_void_clouds.fsh"; }
    /** Half resolution would blur the edges of the cuboids. */
    @Override public boolean halfResolution() { return false; }
    @Override public Bake bake() { return COVER; }
    @Override public double anchorX() { return SkyIslandsVoid.MIN_X / 2.0 + SkyIslandsVoid.MAX_X / 2.0; }
    @Override public double anchorZ() { return SkyIslandsVoid.NORTH_Z / 2.0 + SkyIslandsVoid.SOUTH_Z / 2.0; }
    @Override public Bounds bounds() { return BOUNDS; }
    @Override public boolean reflects() { return false; }
    @Override public double maxViewDistance() { return SkyIslandsVoid.REACH; }

    @Override public boolean inRange(double x, double y, double z) {
        return BOUNDS.groundDistance(x, z) <= SkyIslandsVoid.REACH;
    }

    @Override
    public void upload(EffectProgram program, EffectFrame frame) {
        SmokePlume.Lighting light = SmokePlume.lighting(frame);
        program.set("uSkyMatch", frame.packLighting() ? 1f : 0f);
        program.set("uLevels", 0, (float) (CLOUD_Y - frame.cameraY()), 0);
        program.set("uAreaMin", (float) (SkyIslandsVoid.MIN_X - frame.cameraX()), (float) (SkyIslandsVoid.NORTH_Z - frame.cameraZ()));
        program.set("uAreaMax", (float) (SkyIslandsVoid.MAX_X - frame.cameraX()), (float) (SkyIslandsVoid.SOUTH_Z - frame.cameraZ()));
        program.set("uSkirt", SkyIslandsVoid.skirt(frame.cameraX(), frame.cameraZ()));
        program.set("uNoiseOrigin", wrap(frame.cameraX()), wrap(frame.cameraZ()));
        program.set("uCloudPhase", SkyIslandsVoid.cloudPhase(frame.worldTime(), frame.tickProgress()));
        program.set("uLightDir", light.dirX(), light.dirY(), light.dirZ());
        program.set("uLightColor", light.red(), light.green(), light.blue());
        program.set("uAmbient", light.ambientRed(), light.ambientGreen(), light.ambientBlue());
        program.set("uGlow", Math.max(0, Math.min(1, light.glow())));
    }

    /** A world coordinate within one repeat of the clouds' noise, so they stay fixed to the world. */
    public static float wrap(double coordinate) {
        return (float) (coordinate - Math.floor(coordinate / NOISE_PERIOD) * NOISE_PERIOD);
    }
}
