package me.jamino.wynndhrangelimiter.effects;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmokePlumeTest {
    @Test
    void boundsContainTheBentColumnAndTheRingOfEveryState() {
        WorldEffect.Bounds box = new SmokePlume().bounds();
        assertTrue(box.minY() < SmokePlume.PEAK_Y);
        for (SmokePlume.State state : SmokePlume.State.values()) {
            SmokePlume.Look look = state.look();
            assertTrue(box.maxY() >= SmokePlume.VENT_Y + look.height(), state.name());
            assertTrue(box.minX() <= SmokePlume.PEAK_X - look.topRadius(), state.name());
            assertTrue(box.maxX() >= SmokePlume.PEAK_X + SmokePlume.DRIFT_X * look.drift() + look.topRadius(), state.name());
            assertTrue(box.maxZ() >= SmokePlume.PEAK_Z + SmokePlume.DRIFT_Z * look.drift() + look.topRadius(), state.name());
        }
        // The ring is centred on the column's axis, which is never blown further than the top of the column.
        for (float progress = 0; progress <= 1; progress += 0.05f) {
            for (SmokePlume.Ring ring : new SmokePlume.Ring[] {
                    SmokePlume.Ring.forming(progress), SmokePlume.Ring.dissolving(progress)}) {
                assertTrue(ring.radius() + ring.thickness() <= SmokePlume.MAX_TOP_RADIUS, "reach at " + progress);
                assertTrue(ring.height() <= SmokePlume.State.RING.look().height(),
                        "the ring's core is on the axis of its own column at " + progress);
                assertTrue(ring.height() + ring.thickness() <= SmokePlume.MAX_HEIGHT, "top at " + progress);
            }
        }
    }

    @Test
    void steadyStateIsThePlumeAsItWas() {
        SmokePlume.Plume plume = SmokePlume.plume(SmokePlume.Activity.STEADY, 123456, 0.5f);
        assertEquals(new SmokePlume.Look(SmokePlume.HEIGHT, SmokePlume.TOP_RADIUS, 1, 0, 1), plume.look());
        assertEquals(0f, plume.ring().strength());
        assertEquals(1f, SmokePlume.plume(SmokePlume.Activity.RING, 0, 0).ring().strength());
    }

    @Test
    void scheduleIsTheSameForEveryoneAndPicksEachStateByItsShare() {
        int[] seen = new int[SmokePlume.State.values().length];
        for (long slot = -4000; slot < 4000; slot++) {
            assertEquals(SmokePlume.state(slot), SmokePlume.state(slot), "slot " + slot);
            seen[SmokePlume.state(slot).ordinal()]++;
        }
        int shares = 0;
        for (SmokePlume.State state : SmokePlume.State.values()) shares += state.share();
        for (SmokePlume.State state : SmokePlume.State.values()) {
            double expected = 8000.0 * state.share() / shares;
            assertEquals(expected, seen[state.ordinal()], expected * 0.15, state.name());
        }
    }

    @Test
    void plumeNeverJumpsFromOneTickToTheNext() {
        // Across slot boundaries, through whole transitions, and before the world's first tick.
        SmokePlume.Plume last = SmokePlume.scheduled(-3 * SmokePlume.SLOT_TICKS, 0);
        boolean ringFormed = false;
        boolean ringDissolved = false;
        for (long time = -3 * SmokePlume.SLOT_TICKS + 1; time < 400 * SmokePlume.SLOT_TICKS; time++) {
            // Steady stretches are sampled sparsely: nothing changes in them.
            if (Math.floorMod(time, SmokePlume.SLOT_TICKS) == SmokePlume.TRANSITION_TICKS + 3) {
                time += SmokePlume.SLOT_TICKS - SmokePlume.TRANSITION_TICKS - 6;
                last = SmokePlume.scheduled(time, 0);
                continue;
            }
            SmokePlume.Plume now = SmokePlume.scheduled(time, 0);
            String at = "tick " + time;
            assertEquals(last.look().height(), now.look().height(), 1.0, at);
            assertEquals(last.look().topRadius(), now.look().topRadius(), 1.0, at);
            assertEquals(last.look().drift(), now.look().drift(), 0.005, at);
            assertEquals(last.look().thin(), now.look().thin(), 0.002, at);
            assertEquals(last.look().glow(), now.look().glow(), 0.005, at);
            // A ring that is not there may be anywhere; one that is moves and fades by small steps.
            assertEquals(last.ring().strength(), now.ring().strength(), 0.01, at);
            if (last.ring().strength() > 0 && now.ring().strength() > 0) {
                assertEquals(last.ring().height(), now.ring().height(), 1.0, at);
                assertEquals(last.ring().radius(), now.ring().radius(), 1.0, at);
                assertEquals(last.ring().thickness(), now.ring().thickness(), 0.5, at);
            }
            ringFormed |= now.ring().strength() > last.ring().strength();
            ringDissolved |= now.ring().strength() < last.ring().strength();
            last = now;
        }
        assertTrue(ringFormed && ringDissolved, "a ring came and went in the stretch tested");
    }

    @Test
    void slotIsSpentInItsStateOnceTheChangeIsOver() {
        for (long slot = 0; slot < 50; slot++) {
            SmokePlume.State state = SmokePlume.state(slot);
            SmokePlume.Plume plume = SmokePlume.scheduled(slot * SmokePlume.SLOT_TICKS + SmokePlume.TRANSITION_TICKS, 0);
            assertEquals(state.look(), plume.look(), "slot " + slot);
            assertEquals(state == SmokePlume.State.RING ? 1f : 0f, plume.ring().strength(), "slot " + slot);
        }
        // Partial ticks count: the plume moves between two ticks of a change.
        long changing = 0;
        while (SmokePlume.state(changing) == SmokePlume.state(changing - 1)) changing++;
        long time = changing * SmokePlume.SLOT_TICKS + SmokePlume.TRANSITION_TICKS / 2;
        float a = SmokePlume.scheduled(time, 0).look().height();
        float b = SmokePlume.scheduled(time, 0.5f).look().height();
        float c = SmokePlume.scheduled(time + 1, 0).look().height();
        assertTrue(a != c && Math.abs(b - (a + c) / 2) < Math.abs(c - a) / 2, a + " " + b + " " + c);
    }

    @Test
    void ringLeavesTheVentAsAPuffAndOpensOnTheWayUp() {
        SmokePlume.Ring puff = SmokePlume.Ring.forming(0.05f);
        assertTrue(puff.radius() < puff.thickness() && puff.height() < 60, "a closed puff just over the vent");
        SmokePlume.Ring whole = SmokePlume.Ring.forming(1);
        assertEquals(SmokePlume.Ring.WHOLE, whole);
        assertTrue(whole.radius() > 2 * whole.thickness(), "with a hole in it once it has risen");
        assertEquals(SmokePlume.Ring.WHOLE, SmokePlume.Ring.dissolving(0));
        assertEquals(0f, SmokePlume.Ring.dissolving(1).strength());
        assertTrue(SmokePlume.Ring.dissolving(1).radius() > whole.radius(), "it widens as it goes");
    }

    @Test
    void everyStyleHasAShaderBuiltOnTheSharedColumn() {
        for (SmokePlume.Style style : SmokePlume.Style.values()) {
            String source = EffectProgram.source(style.shader());
            assertTrue(source.contains("float density(vec3 q, int octaves)"), style.name());
            assertTrue(source.contains("uniform vec4 uRing;") && source.contains("uniform float uThin;"), style.name());
            assertTrue(!source.contains("#include"), style.name());
        }
    }

    @Test
    void sunRisesInTheEastAndTheMoonTakesOverAtNight() {
        SmokePlume.Lighting noon = SmokePlume.lighting(6000, 0);
        assertTrue(noon.dirY() > 0.9f, "noon light comes from above");
        assertTrue(SmokePlume.lighting(1500, 0).dirX() > 0.5f, "morning light comes from the east");
        assertTrue(SmokePlume.lighting(10500, 0).dirX() < -0.5f, "evening light comes from the west");

        SmokePlume.Lighting midnight = SmokePlume.lighting(18000, 0);
        assertTrue(midnight.dirY() > 0.9f, "the moon is overhead at midnight");
        assertTrue(midnight.red() < 0.2f && midnight.blue() > midnight.red(), "moonlight is dim and blue");
        assertTrue(midnight.glow() > noon.glow(), "the crater glow shows at night");
        assertTrue(SmokePlume.lighting(6000, 1).green() < noon.green(), "rain dims the sun");
    }

    @Test
    void lightDirectionIsAlwaysAUnitVectorAboveTheHorizon() {
        for (long time = 0; time < 24000; time += 250) {
            SmokePlume.Lighting light = SmokePlume.lighting(time, 0);
            double length = Math.sqrt(light.dirX() * light.dirX() + light.dirY() * light.dirY()
                    + light.dirZ() * light.dirZ());
            assertEquals(1.0, length, 1e-4, "time " + time);
            assertTrue(light.dirY() > 0, "time " + time);
        }
    }

    @Test
    void lightDirectionNeverJumpsBetweenSunAndMoon() {
        // The sun sets in the west as the moon rises in the east: the light has to swing across, not snap.
        for (boolean pack : new boolean[] {false, true}) {
            double widest = 0;
            for (long time = 0; time < 24000; time += 10) {
                SmokePlume.Lighting a = SmokePlume.lighting(time, 0, pack, -40);
                SmokePlume.Lighting b = SmokePlume.lighting(time + 10, 0, pack, -40);
                double dot = a.dirX() * b.dirX() + a.dirY() * b.dirY() + a.dirZ() * b.dirZ();
                widest = Math.max(widest, Math.toDegrees(Math.acos(Math.min(1, dot))));
            }
            assertTrue(widest < 4, "widest turn in half a second is " + widest + " degrees, pack sun " + pack);
        }
        assertTrue(SmokePlume.lighting(12300, 0).dirX() < -0.5f, "still lit from the sunset just after it");
        assertTrue(SmokePlume.lighting(13500, 0).dirX() > 0.5f, "and from the rising moon once it is dark");
    }

    @Test
    void risingPatternWrapsWithoutAJump() {
        // 32000 ticks at 4.8 blocks/s is exactly six repeats of the noise pattern.
        assertEquals(0.0, 32000 / 20.0 * SmokePlume.RISE_SPEED % SmokePlume.SCROLL_PERIOD, 1e-9);
        assertEquals(SmokePlume.scroll(0, 0.5f), SmokePlume.scroll(32000, 0.5f), 1e-4);
        assertEquals(SmokePlume.scroll(100, 0), SmokePlume.scroll(-31900, 0), 1e-4);
        float step = SmokePlume.scroll(201, 0) - SmokePlume.scroll(200, 0);
        assertEquals(SmokePlume.RISE_SPEED / 20.0, step, 1e-3);
    }

    @Test
    void packSunPathTiltsTheLightOutOfTheEastWestPlane() {
        SmokePlume.Lighting flat = SmokePlume.lighting(6000, 0, true, 0);
        assertEquals(0f, flat.dirZ(), 1e-6, "an untilted pack sun passes straight overhead");
        assertEquals(1f, flat.dirY(), 1e-6);

        SmokePlume.Lighting tilted = SmokePlume.lighting(6000, 0, true, -40);
        assertEquals(Math.sin(Math.toRadians(40)), tilted.dirZ(), 1e-5, "a negative rotation leans the noon sun south");
        assertEquals(Math.cos(Math.toRadians(40)), tilted.dirY(), 1e-5);
        assertTrue(SmokePlume.lighting(6000, 0, true, 40).dirZ() < -0.6f, "and a positive one north");

        SmokePlume.Lighting moon = SmokePlume.lighting(18000, 0, true, -40);
        assertEquals(tilted.dirZ(), moon.dirZ(), 1e-5, "the moon is opposite the sun, so it leans the same way at midnight");
        assertTrue(moon.dirY() > 0.7f);

        SmokePlume.Lighting morning = SmokePlume.lighting(1500, 0, true, -40);
        assertTrue(morning.dirX() > 0.5f, "still from the east in the morning");
        for (long time = 0; time < 24000; time += 500) {
            SmokePlume.Lighting light = SmokePlume.lighting(time, 0, true, -40);
            assertEquals(1.0, Math.sqrt(light.dirX() * light.dirX() + light.dirY() * light.dirY()
                    + light.dirZ() * light.dirZ()), 1e-5, "unit direction at " + time);
            assertTrue(light.dirY() > 0, "light from above at " + time);
        }
        assertEquals(SmokePlume.lighting(6000, 0), SmokePlume.lighting(6000, 0, false, -40), "without a pack the path is fixed");
    }

    @Test
    void skyReferenceFollowsTheLightSoTheMatchKeepsItsShape() {
        float noon = SmokePlume.skyReference(SmokePlume.lighting(6000, 0));
        float midnight = SmokePlume.skyReference(SmokePlume.lighting(18000, 0));
        assertTrue(noon > 0.7f && noon < 1.1f, "a sunlit plume is about as bright as a daytime horizon: " + noon);
        assertTrue(midnight > 0.05f && midnight < 0.2f, "and dim under the moon: " + midnight);
        assertTrue(SmokePlume.skyReference(SmokePlume.lighting(6000, 1)) < noon, "dimmer in rain");
    }

    @Test
    void skyIsComparedWithTheReferenceOfTheTimeItWasSeen() {
        // The probe keeps the reference beside the sky's colour, and the effects divide by that one.
        String probe = EffectProgram.source("fog_probe.fsh");
        assertTrue(probe.contains("vec4 seen = vec4(colour / count, uReference);"));
        assertTrue(EffectProgram.source("smoke_plume.fsh").contains("float follow = uReference / max(sky.a, 1.0e-3);"));
    }
}
