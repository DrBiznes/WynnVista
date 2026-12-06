package me.jamino.wynndhrangelimiter.effects;

/**
 * The mist of the Mistwoods, seen from outside the woods and from above them: a body of mist that fills the
 * basin up into the crowns of the giant trees, piles up against the citadel's wall and the mountains, and goes
 * over the low walls towards Timasca and Hyloch. Placement and timing rules; the look is in the shader.
 *
 * <p>Inside the woods the server already fogs the view: the biome there has a fog colour and a fog end distance
 * of its own, which the game draws, and WynnIris draws again after a shader pack. That fog is on the screen,
 * not in the world, and is gone one step outside the biome. This effect is the same mist seen from where that
 * fog is not: as the biome's fog comes on, the effect goes out. The biome's outline is coarser than the woods'
 * and the mist does not follow it; a camera in the mist but not in the biome is fogged by the mist itself.
 */
public final class MistwoodsMist implements WorldEffect {
    public static final String ID = "mistwoods_mist";

    /** The area's map, {@code scripts/mask_tool.py reduce-mistwoods} of {@code masks/mistwoods.wvmask}. */
    public static final String MAP = "mistwoods.png";
    public static final int MAP_MIN_X = -1728;
    public static final int MAP_MIN_Z = -1040;
    public static final int MAP_SIZE_X = 816;
    public static final int MAP_SIZE_Z = 576;

    /**
     * The woods lie in a basin with its floor at about y 50. Their lower canopy ends at about y 100 and the
     * crowns of the giant trees reach from about y 128 to y 215. The map's top is at {@link #TOP_Y} over the
     * middle of the woods, in those crowns, and the billows stand up to {@link #RISE} blocks above it.
     * {@link #FLOOR_Y} is below the woods' floor and below the ground of Timasca behind the industrial wall,
     * at about y 33, where mistpools lie.
     */
    public static final double TOP_Y = 165;
    public static final double FLOOR_Y = 28;
    public static final double RISE = 24;

    /** Blocks from the box, along the ground, beyond which the mist is not drawn. */
    public static final double REACH = 1400;

    /** Blocks per repeat of the noise, and the ticks after which the moving patterns repeat. */
    public static final double NOISE_PERIOD = 2048;
    public static final long CYCLE_TICKS = 128000;

    /**
     * A fog end nearer than this many blocks is a biome's own fog, the Mistwoods' among them; the game's
     * default is 1024.
     */
    public static final float FOG_NEAR = 600;

    /**
     * Seconds over which the mist goes out as the biome's fog comes on, or comes back as it goes: WynnIris
     * eases its fog by 5% a frame, which is all but 1/e of the way in a third of a second at 60 frames a second.
     */
    public static final double FOG_EASE = 0.4;

    /**
     * Blocks past the map's south side the mist runs on for, thinning out. The map ends at z -465, some 40
     * blocks short of the wall to the wastelands, which could not be recorded; the mist goes on over that wall
     * and a little into the wastelands, which no player can reach: barriers stand at the wall. On the map's
     * other sides there is no mist.
     */
    public static final double SKIRT = 56;

    /** The share of the biome's fog from which the shader draws nothing of the mist. */
    public static final float GONE = 0.996f;

    /** {@code -Dwynnvista.mist.fakeFog=true}: as if the camera stood in the biome's fog, which the fixture has not. */
    private static final boolean FAKE_FOG = Boolean.getBoolean("wynnvista.mist.fakeFog");
    /** {@code -Dwynnvista.mist.phase=0.3}: the moving patterns held still there, to compare two runs' frames. */
    private static final float PINNED_PHASE = Float.parseFloat(System.getProperty("wynnvista.mist.phase", "-1"));
    private static final String VARIANT = System.getProperty("wynnvista.mist.variant", "");

    private static final Bounds BOUNDS = new Bounds(MAP_MIN_X, FLOOR_Y, MAP_MIN_Z,
            MAP_MIN_X + MAP_SIZE_X, TOP_Y + RISE, MAP_MIN_Z + MAP_SIZE_Z + SKIRT);

    /** How far the camera is in a biome's fog, 0..1, and when that was last worked out. */
    private float inFog;
    private long inFogAt;

    @Override public String id() { return ID; }
    @Override public String name() { return "Mistwoods Mist"; }
    @Override public String description() {
        return "Mist that fills the Mistwoods up into the crowns of the giant trees, seen from outside the woods";
    }
    /**
     * {@code -Dwynnvista.mist.variant=base} draws the shader as it was before the performance work, and
     * {@code =ab} the two in turn, a batch of the effect profile each, to time one against the other in one run.
     */
    @Override public String shader() {
        boolean base = "base".equals(VARIANT) || "ab".equals(VARIANT) && (EffectProfile.batch() & 1) == 1;
        return base ? "mistwoods_mist_base.fsh" : "mistwoods_mist.fsh";
    }
    @Override public String terrainMap() { return MAP; }
    /** The mist is light: squared, a vine's share of its pixels let the mist behind it through as a pale ghost. */
    @Override public float edgeSharePower() { return 0.5f; }
    /** The woods' water lies under the mist. */
    @Override public boolean reflects() { return false; }
    /** Aldwell. */
    @Override public double anchorX() { return -1305; }
    @Override public double anchorZ() { return -686; }
    @Override public Bounds bounds() { return BOUNDS; }
    @Override public double maxViewDistance() { return REACH; }

    /** From the box, not from Aldwell: the woods are 800 blocks across. */
    @Override public boolean inRange(double x, double y, double z) {
        return BOUNDS.groundDistance(x, z) <= REACH;
    }

    /**
     * The hand-over to the biome's fog is worked out here, once a frame, and not while drawing: once the fog
     * has taken over the mist is not drawn, and it has to come back when the fog goes.
     */
    @Override
    public boolean shown(EffectFrame frame) {
        long now = System.nanoTime();
        inFog = ease(inFog, fogTarget(FAKE_FOG ? 0 : frame.fogEnd()), inFogAt == 0 ? Double.MAX_VALUE : (now - inFogAt) / 1.0e9);
        inFogAt = now;
        return inFog < GONE;
    }

    @Override
    public void upload(EffectProgram program, EffectFrame frame) {
        SmokePlume.Lighting light = SmokePlume.lighting(frame);
        program.set("uSkyMatch", frame.packLighting() ? 1f : 0f);
        program.set("uMap", (float) (MAP_MIN_X - frame.cameraX()), (float) (MAP_MIN_Z - frame.cameraZ()), MAP_SIZE_X,
                MAP_SIZE_Z);
        program.set("uCameraY", (float) frame.cameraY());
        program.set("uNoiseOrigin", wrap(frame.cameraX()), wrap(frame.cameraZ()));
        program.set("uPhase", PINNED_PHASE >= 0 ? PINNED_PHASE : phase(frame.worldTime(), frame.tickProgress()));
        program.set("uLightDir", light.dirX(), light.dirY(), light.dirZ());
        program.set("uLightColor", light.red(), light.green(), light.blue());
        program.set("uAmbient", light.ambientRed(), light.ambientGreen(), light.ambientBlue());
        program.set("uGlow", Math.max(0, Math.min(1, light.glow())));
        program.set("uInBiomeFog", inFog);
    }

    /** 1 where a fog end distance is a biome's own fog, 0 where it is the game's default. */
    public static float fogTarget(float fogEnd) {
        return fogEnd < FOG_NEAR ? 1 : 0;
    }

    /** `current` moved towards `target` as far as `seconds` allow: all but 1/e of the way in {@link #FOG_EASE}. */
    public static float ease(float current, float target, double seconds) {
        if (seconds <= 0) return current;
        return (float) (target + (current - target) * Math.exp(-seconds / FOG_EASE));
    }

    /**
     * A world coordinate within one repeat of the noise, so the patterns stay fixed to the world while the
     * shader works with small numbers.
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
}
