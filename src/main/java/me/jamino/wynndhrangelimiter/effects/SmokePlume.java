package me.jamino.wynndhrangelimiter.effects;

import me.jamino.wynndhrangelimiter.ModConfig;

import java.util.List;

/** The smoke column rising from Mount Wynn's crater: placement, shape and lighting rules. */
public final class SmokePlume implements WorldEffect {
    public static final String ID = "smoke_plume";

    /** Peak of Mount Wynn; the smoke starts just below the rim, inside the crater. */
    public static final double PEAK_X = -183;
    public static final double PEAK_Y = 205;
    public static final double PEAK_Z = -1964;
    public static final double VENT_Y = PEAK_Y - 12;

    /**
     * Column height, radius at the vent and at the top, and how far the top has blown downwind (east, slightly
     * south), of the plume at its usual size ({@link State#STEADY}).
     */
    public static final float HEIGHT = 520;
    public static final float VENT_RADIUS = 14;
    public static final float TOP_RADIUS = 170;
    public static final float DRIFT_X = 150;
    public static final float DRIFT_Z = 70;

    /** The most any state makes of each, which the bounds are sized for. */
    public static final float MAX_HEIGHT = 580;
    public static final float MAX_TOP_RADIUS = 215;
    public static final float MAX_DRIFT = 1.15f;

    /**
     * The smoke ring at rest: the height of its core above the vent, the radius of the circle the core lies on
     * and the radius of the tube of smoke around it. It hangs above the height at which the blocky style
     * hands over to its coarsest cubes, so that a ray never crosses more of them than that style walks.
     */
    public static final float RING_HEIGHT = 260;
    public static final float RING_RADIUS = 105;
    public static final float RING_THICKNESS = 46;

    /**
     * The plume holds one state for a slot of world time and spends the start of the slot changing into it
     * from the one before. The state of a slot comes from the slot's number alone, so every player on a world
     * sees the same plume, whenever they joined, with nothing sent between them.
     */
    public static final long SLOT_TICKS = 6000;
    public static final long TRANSITION_TICKS = 900;

    /** Blocks the noise pattern climbs per second, and the distance after which it repeats exactly. */
    public static final double RISE_SPEED = 4.8;
    public static final double SCROLL_PERIOD = 1280;

    /** How the plume is drawn; both styles share its placement, shape and lighting. */
    public enum Style {
        REALISTIC("Realistic", "smoke_plume.fsh"),
        /** Translucent cubes in the manner of the Better Clouds mod. */
        BLOCKY("Blocky", "smoke_plume_blocky.fsh");

        private final String label;
        private final String shader;

        Style(String label, String shader) {
            this.label = label;
            this.shader = shader;
        }

        public String label() { return label; }
        public String shader() { return shader; }
    }

    public static final EffectOption.Choice<Style> STYLE = new EffectOption.Choice<>("style", "Style",
            "Blocky: translucent cubes. Realistic: soft volumetric smoke", Style.class, Style.BLOCKY, Style::label);

    /**
     * What the mountain is doing. Each state is a set of numbers for the one shape both styles draw, so the
     * plume passes from one to the next without a cut.
     *
     * @param share how often the schedule picks it, against the sum of all shares
     * @param thin  added to the threshold the noise has to beat: above 0 less smoke survives, below 0 more
     * @param drift the share of {@link #DRIFT_X} and {@link #DRIFT_Z} the top is blown
     * @param glow  the share of the crater's glow at night
     */
    public enum State {
        /** The plume as it always was. */
        STEADY("Steady", 3, HEIGHT, TOP_RADIUS, 1f, 0f, 1f),
        /** A thin, short trail: the mountain at rest. */
        WISP("Wisp", 2, 360, 80, 0.8f, 0.14f, 0.6f),
        /** A tall, wide, dense column over a brighter crater. */
        BILLOWING("Billowing", 2, MAX_HEIGHT, MAX_TOP_RADIUS, MAX_DRIFT, -0.07f, 1.6f),
        /** A ring of smoke hanging over the summit, with a thin column rising into it. */
        RING("Ring", 1, 340, 95, 0.35f, 0.09f, 1f);

        private final String label;
        private final int share;
        private final Look look;

        State(String label, int share, float height, float topRadius, float drift, float thin, float glow) {
            this.label = label;
            this.share = share;
            this.look = new Look(height, topRadius, drift, thin, glow);
        }

        public String label() { return label; }
        public int share() { return share; }
        public Look look() { return look; }
    }

    /** Whether the plume follows the schedule or is held in one state. */
    public enum Activity {
        DYNAMIC("Dynamic", null),
        STEADY(State.STEADY.label(), State.STEADY),
        WISP(State.WISP.label(), State.WISP),
        BILLOWING(State.BILLOWING.label(), State.BILLOWING),
        RING(State.RING.label(), State.RING);

        private final String label;
        private final State held;

        Activity(String label, State held) {
            this.label = label;
            this.held = held;
        }

        public String label() { return label; }
        /** The state held, or null to follow the schedule. */
        public State held() { return held; }
    }

    public static final EffectOption.Choice<Activity> ACTIVITY = new EffectOption.Choice<>("activity", "Activity",
            "Dynamic: the smoke changes every few minutes between a steady column, a wisp, a billowing cloud "
                    + "and, rarely, a ring over the summit, the same for every player on a world. "
                    + "The others hold one of those", Activity.class, Activity.DYNAMIC, Activity::label);

    /** The column of a state, or of a moment between two. */
    public record Look(float height, float topRadius, float drift, float thin, float glow) {
        Look towards(Look other, float t) {
            return new Look(lerp(height, other.height, t), lerp(topRadius, other.topRadius, t),
                    lerp(drift, other.drift, t), lerp(thin, other.thin, t), lerp(glow, other.glow, t));
        }
    }

    /**
     * The smoke ring of a moment: where its core is and how much of it there is, from 0 (none) to 1.
     */
    public record Ring(float height, float radius, float thickness, float strength) {
        public static final Ring NONE = new Ring(RING_HEIGHT, RING_RADIUS, RING_THICKNESS, 0);
        public static final Ring WHOLE = new Ring(RING_HEIGHT, RING_RADIUS, RING_THICKNESS, 1);

        /**
         * A puff leaves the vent, climbs fast and then slowly, and widens until a hole opens in the middle
         * of it; progress runs from 0 to 1.
         */
        static Ring forming(float progress) {
            float climb = 1 - (1 - progress) * (1 - progress);
            return new Ring(lerp(20, RING_HEIGHT, climb), RING_RADIUS * progress,
                    lerp(22, RING_THICKNESS, progress), smoothstep(0, 0.2f, progress));
        }

        /** The ring goes on rising, widens and breaks up into puffs; progress runs from 0 to 1. */
        static Ring dissolving(float progress) {
            return new Ring(RING_HEIGHT + 50 * progress, RING_RADIUS * (1 + 0.3f * progress),
                    RING_THICKNESS * (1 + 0.25f * progress), 1 - smoothstep(0, 1, progress));
        }
    }

    /** Everything about the plume that changes with its state, at one moment. */
    public record Plume(Look look, Ring ring) {}

    /** Sized for the largest column of any state; the ring, where it reaches past its own column, is inside it. */
    private static final Bounds BOUNDS = new Bounds(PEAK_X - MAX_TOP_RADIUS, VENT_Y, PEAK_Z - MAX_TOP_RADIUS,
            PEAK_X + DRIFT_X * MAX_DRIFT + MAX_TOP_RADIUS, VENT_Y + MAX_HEIGHT,
            PEAK_Z + DRIFT_Z * MAX_DRIFT + MAX_TOP_RADIUS);

    /** For a fixture: the tick the schedule is read at in place of the world's, to shoot a chosen moment. */
    private static final long PINNED_TIME = Long.getLong("wynnvista.plume.time", -1);

    /** Light arriving at the plume: a unit direction towards the light, its colour, the sky ambient and the crater glow. */
    public record Lighting(float dirX, float dirY, float dirZ,
                           float red, float green, float blue,
                           float ambientRed, float ambientGreen, float ambientBlue,
                           float glow) {}

    @Override public String id() { return ID; }
    @Override public String name() { return "Mount Wynn Smoke Plume"; }
    @Override public String description() { return "Smoke rising from the crater of Mount Wynn"; }
    @Override public List<EffectOption> options() { return List.of(STYLE, ACTIVITY); }
    @Override public String shader() { return ModConfig.effectChoice(ID, STYLE).shader(); }
    /** Half resolution would blur the cube edges the blocky style is made of. */
    @Override public boolean halfResolution() { return ModConfig.effectChoice(ID, STYLE) != Style.BLOCKY; }
    @Override public double anchorX() { return PEAK_X; }
    @Override public double anchorZ() { return PEAK_Z; }
    @Override public Bounds bounds() { return BOUNDS; }

    /** Beyond this the plume is a few pixels wide; the main map is at most about 4,300 blocks from the peak. */
    @Override public double maxViewDistance() { return 9000; }

    @Override
    public void upload(EffectProgram program, EffectFrame frame) {
        Lighting light = lighting(frame);
        program.set("uSkyMatch", frame.packLighting() ? 1f : 0f);
        program.set("uVent", (float) (PEAK_X - frame.cameraX()), (float) (VENT_Y - frame.cameraY()),
                (float) (PEAK_Z - frame.cameraZ()));
        Plume plume = plume(ModConfig.effectChoice(ID, ACTIVITY),
                PINNED_TIME >= 0 ? PINNED_TIME : frame.worldTime(), PINNED_TIME >= 0 ? 0 : frame.tickProgress());
        Look look = plume.look();
        Ring ring = plume.ring();
        program.set("uShape", look.height(), VENT_RADIUS, look.topRadius());
        program.set("uDrift", DRIFT_X * look.drift(), DRIFT_Z * look.drift());
        program.set("uThin", look.thin());
        program.set("uRing", ring.height(), ring.radius(), ring.thickness(), ring.strength());
        program.set("uScroll", scroll(frame.worldTime(), frame.tickProgress()));
        program.set("uLightDir", light.dirX(), light.dirY(), light.dirZ());
        program.set("uLightColor", light.red(), light.green(), light.blue());
        program.set("uAmbient", light.ambientRed(), light.ambientGreen(), light.ambientBlue());
        program.set("uGlow", light.glow() * look.glow());
    }

    /** The plume of a moment: the held state, or what the schedule makes of the world's time. */
    public static Plume plume(Activity activity, long worldTime, float tickProgress) {
        State held = activity.held();
        if (held != null) return new Plume(held.look(), held == State.RING ? Ring.WHOLE : Ring.NONE);
        return scheduled(worldTime, tickProgress);
    }

    /**
     * The scheduled plume: the state of the slot the time is in, and through the first
     * {@link #TRANSITION_TICKS} of the slot the change into it from the state of the slot before.
     */
    public static Plume scheduled(long worldTime, float tickProgress) {
        long slot = Math.floorDiv(worldTime, SLOT_TICKS);
        State now = state(slot);
        State before = state(slot - 1);
        float progress = Math.min(1, (Math.floorMod(worldTime, SLOT_TICKS) + tickProgress) / TRANSITION_TICKS);
        if (now == before || progress >= 1) return new Plume(now.look(), now == State.RING ? Ring.WHOLE : Ring.NONE);
        Ring ring = now == State.RING ? Ring.forming(progress)
                : before == State.RING ? Ring.dissolving(progress) : Ring.NONE;
        return new Plume(before.look().towards(now.look(), smoothstep(0, 1, progress)), ring);
    }

    /** The state of a slot, picked by its number alone and as often as the state's share says. */
    public static State state(long slot) {
        // SplitMix64: neighbouring slot numbers give unrelated picks.
        long hash = slot + 0x9E3779B97F4A7C15L;
        hash = (hash ^ (hash >>> 30)) * 0xBF58476D1CE4E5B9L;
        hash = (hash ^ (hash >>> 27)) * 0x94D049BB133111EBL;
        hash ^= hash >>> 31;
        int total = 0;
        for (State state : State.values()) total += state.share();
        int pick = (int) Long.remainderUnsigned(hash, total);
        for (State state : State.values()) {
            pick -= state.share();
            if (pick < 0) return state;
        }
        throw new AssertionError();
    }

    /** Vertical offset of the rising noise pattern, wrapped where the pattern repeats so it never jumps. */
    public static float scroll(long worldTime, float tickProgress) {
        double seconds = (Math.floorMod(worldTime, 32000L) + tickProgress) / 20.0;
        return (float) ((seconds * RISE_SPEED) % SCROLL_PERIOD);
    }

    /**
     * Sun or moon light for a time of day in ticks (0 = sunrise, 6000 = noon). The sun rises in the east (+X)
     * and sets in the west, as in vanilla.
     */
    public static Lighting lighting(long timeOfDay, float rain) {
        return lighting(timeOfDay, rain, false, 0);
    }

    /** The light of a frame: under a shader pack it comes from where that pack puts its sun and moon. */
    public static Lighting lighting(EffectFrame frame) {
        return lighting(frame.timeOfDay(), frame.rain(), frame.packLighting(), frame.sunPathRotation());
    }

    /**
     * @param packSun         true to follow a shader pack's sun path instead of the fixed one above
     * @param sunPathRotation that pack's {@code sunPathRotation} in degrees: the path is tilted about the
     *                        east-west axis, towards the north at noon for a positive value
     */
    public static Lighting lighting(long timeOfDay, float rain, boolean packSun, float sunPathRotation) {
        double angle = Math.floorMod(timeOfDay, 24000L) / 24000.0 * Math.PI * 2;
        float sunX = (float) Math.cos(angle);
        float sunY = (float) Math.sin(angle);
        float day = smoothstep(-0.3f, 0.1f, sunY);
        float high = smoothstep(0.0f, 0.4f, Math.abs(sunY));
        float dim = 1 - 0.55f * clamp(rain);
        float sun = day * dim;
        float moon = (1 - day) * 0.16f;
        // Iris places the sun at RotY(-90) RotZ(rotation) RotX(sky angle) of straight up; the moon is opposite.
        double tilt = Math.toRadians(sunPathRotation);
        double[] toSun = towards(sunX, Math.max(sunY, 0), packSun, tilt);
        double[] toMoon = towards(-sunX, Math.max(-sunY, 0), packSun, tilt);
        // The sun and the moon are on opposite sides of the sky, so handing the light from one to the other
        // at a fixed moment would throw the shadows across the plume in a single frame. Each pulls the
        // direction by how bright it is instead: through twilight the light swings in an arc over the top,
        // and it is halfway when the two are equally dim and the shading is at its faintest. The square
        // roots spread the swing over most of a minute of twilight.
        double sunPull = Math.sqrt(sun);
        double moonPull = Math.sqrt(moon);
        double share = moonPull / (sunPull + moonPull);
        double between = Math.acos(Math.max(-1, Math.min(1,
                toSun[0] * toMoon[0] + toSun[1] * toMoon[1] + toSun[2] * toMoon[2])));
        double fromSun = 1;
        double fromMoon = 0;
        if (between > 1e-4) {
            fromSun = Math.sin((1 - share) * between) / Math.sin(between);
            fromMoon = Math.sin(share * between) / Math.sin(between);
        }
        float dirX = (float) (fromSun * toSun[0] + fromMoon * toMoon[0]);
        float dirY = (float) (fromSun * toSun[1] + fromMoon * toMoon[1]);
        float dirZ = (float) (fromSun * toSun[2] + fromMoon * toMoon[2]);
        float red = sun * lerp(1.00f, 0.92f, high) + moon * 0.55f;
        float green = sun * lerp(0.58f, 0.90f, high) + moon * 0.68f;
        float blue = sun * lerp(0.36f, 0.86f, high) + moon * 1.00f;
        float ambient = lerp(0.08f, 0.62f, day) * dim;
        return new Lighting(dirX, dirY, dirZ, red, green, blue,
                ambient * 0.92f, ambient * 0.97f, ambient * lerp(1.45f, 1.10f, day),
                lerp(1.0f, 0.1f, day));
    }

    /**
     * Unit direction towards the sun or moon, given its east-west position and its height above the horizon
     * (0 once it has set). The light is kept off the horizon so the plume is never lit exactly edge-on.
     */
    private static double[] towards(double x, double height, boolean packSun, double tilt) {
        double y = Math.max(packSun ? height * Math.cos(tilt) : height, 0.12);
        double z = packSun ? -height * Math.sin(tilt) : 0.25;
        double length = Math.sqrt(x * x + y * y + z * z);
        return new double[] {x / length, y / length, z / length};
    }

    /**
     * Brightness of a middling part of an effect under this light, to compare with the sky a shader pack
     * has drawn: three quarters of the sky light and somewhat under half of the sun or moon. The fog probe
     * keeps it beside each band of sky it saw, and a sky that has gone out of view is scaled by how much it
     * has changed since.
     */
    public static float skyReference(Lighting light) {
        return 0.75f * luminance(light.ambientRed(), light.ambientGreen(), light.ambientBlue())
                + 0.45f * luminance(light.red(), light.green(), light.blue());
    }

    private static float luminance(float red, float green, float blue) {
        return 0.2126f * red + 0.7152f * green + 0.0722f * blue;
    }

    private static float clamp(float value) {
        return Math.max(0, Math.min(1, value));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        float t = clamp((x - edge0) / (edge1 - edge0));
        return t * t * (3 - 2 * t);
    }
}
