package me.jamino.wynndhrangelimiter.effects;

import me.jamino.wynndhrangelimiter.visibility.MaskMode;
import me.jamino.wynndhrangelimiter.visibility.RegionPolicy;
import me.jamino.wynndhrangelimiter.visibility.VisibilitySnapshot;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MistwoodsMistTest {
    private static final String OVERWORLD = "minecraft:overworld";

    @Test
    void shaderIsBuiltOnTheLevelsThePlacementNames() {
        MistwoodsMist mist = new MistwoodsMist();
        String source = EffectProgram.source(mist.shader());
        assertFalse(source.contains("#include"));
        assertTrue(source.contains("const float TOP = " + (int) MistwoodsMist.TOP_Y + ".0;"));
        assertTrue(source.contains("const float FLOOR = " + (int) MistwoodsMist.FLOOR_Y + ".0;"));
        assertTrue(source.contains("const float RISE = " + (int) MistwoodsMist.RISE + ".0;"));
        assertTrue(source.contains("const float SKIRT = " + (int) MistwoodsMist.SKIRT + ".0;"));
        assertTrue(source.contains("const float PERIOD = " + (int) MistwoodsMist.NOISE_PERIOD + ".0;"));
        assertTrue(mist.options().isEmpty());
        assertEquals(MistwoodsMist.MAP, mist.terrainMap());
    }

    @Test
    void billowsStayUnderTheBoxesTop() {
        String source = EffectProgram.source(new MistwoodsMist().shader());
        // The most the surface stands above the map's top: the swell, the billows at their fullest, the puffs
        // on them and the fraying.
        assertTrue(source.contains("const float SWELL = 8.0;"));
        assertTrue(source.contains("const float BILLOW = 15.0;"));
        assertTrue(source.contains("const float PUFF = 5.0;"));
        assertTrue(source.contains("const float WISP = 3.5;"));
        assertTrue(source.contains("BILLOW * (2.0 * shape - 0.9)"));
        assertTrue(source.contains("PUFF * (2.0 * billow(vec3(place * 8.0 + 0.11, lift * 8.0)) - 0.8)"));
        // A sample that is 0 where it should be 1 would cut the billows off flat; they are faded out instead
        // over the last blocks, which is the gap between the two.
        double highest = 8 + 15 * 1.1 + 5 * 1.2 + 3.5;
        assertTrue(highest > MistwoodsMist.RISE && highest < MistwoodsMist.RISE + 12, "highest " + highest);
    }

    @Test
    void movingPatternsWrapWithoutAJump() {
        String source = EffectProgram.source(new MistwoodsMist().shader());
        // Everything the shader multiplies uPhase by is a whole number of noise repeats: the wind, and the
        // turning over of the billows, which is an eighth of CHURN at scale 1 and is only used from scale 2 up
        // in steps that double.
        for (String whole : new String[] {"const vec2 WIND = vec2(-3.0, 1.0);", "const float CHURN = 12.0;",
                "const float TONGUES = 8.0;", "const float POUR = 19.0;",
                "0.23 + FALL_GRAIN * past - POUR * uPhase", "float lift = y / PERIOD - CHURN * uPhase / 8.0;"}) {
            assertTrue(source.contains(whole), whole);
        }
        assertFalse(source.contains("lift)"), "the turning over is never used at scale 1, where it is 1.5 repeats");
        assertTrue(source.contains("lift * 2.0") && source.contains("lift * 4.0") && source.contains("lift * 8.0")
                && source.contains("lift * 16.0"));
        assertEquals(MistwoodsMist.phase(0, 0.5f), MistwoodsMist.phase(MistwoodsMist.CYCLE_TICKS, 0.5f), 1e-7);
        for (long time = -300000; time < 300000; time += 7777) {
            float phase = MistwoodsMist.phase(time, 0);
            assertTrue(phase >= 0 && phase < 1, "time " + time);
        }
        assertEquals(10.5f, MistwoodsMist.wrap(10.5), 1e-4);
        assertEquals(MistwoodsMist.wrap(-1305.25), MistwoodsMist.wrap(-1305.25 + MistwoodsMist.NOISE_PERIOD), 1e-3);
        // No repeat of the noise ends inside the woods, where a pattern that is not a whole number of repeats
        // would jump: they lie between x -2048 and 0 and between z -2048 and 0.
        WorldEffect.Bounds box = new MistwoodsMist().bounds();
        assertTrue(box.minX() > -MistwoodsMist.NOISE_PERIOD && box.maxX() < 0);
        assertTrue(box.minZ() > -MistwoodsMist.NOISE_PERIOD && box.maxZ() < 0);
        // The wind drifts the mist a block a second.
        double blocks = Math.hypot(3, 1) * MistwoodsMist.NOISE_PERIOD;
        assertEquals(1.0, blocks / (MistwoodsMist.CYCLE_TICKS / 20.0), 0.02);
    }

    @Test
    void mapMatchesTheBoxItIsPlacedOn() throws IOException {
        BufferedImage map = map();
        assertEquals(MistwoodsMist.MAP_SIZE_X, map.getWidth());
        assertEquals(MistwoodsMist.MAP_SIZE_Z, map.getHeight());
        assertEquals(0, Math.floorMod(MistwoodsMist.MAP_MIN_X, 16));
        assertEquals(0, Math.floorMod(MistwoodsMist.MAP_MIN_Z, 16));
        // Aldwell is in the woods; Fort Tericen, on Hyloch's side, is not.
        assertEquals(255, outline(map, -1305, -686));
        assertEquals(0, outline(map, -1231, -1033));
        // The wall and castles towards Hyloch end the mist: none in the castle north of Aldwell or on the
        // ground behind the wall, all of it on the woods' side of both.
        assertEquals(0, outline(map, -1300, -890));
        assertEquals(0, outline(map, -1150, -980));
        assertEquals(255, outline(map, -1300, -850));
        assertEquals(255, outline(map, -1100, -915));
        // East of the last castle the woods run on behind the wall, and so does the mist.
        assertEquals(255, outline(map, -1085, -960));
        // On the woods' side of the industrial wall there is all of it, and far into Timasca none.
        assertEquals(255, outline(map, -1605, -560));
        assertEquals(0, outline(map, -1700, -550));
    }

    @Test
    void topIsHighOverTheWoodsAndComesDownToTheWalls() throws IOException {
        BufferedImage map = map();
        // In the crowns of the giant trees over the middle of the woods and against the citadel.
        assertEquals((int) MistwoodsMist.TOP_Y, top(map, -1305, -686));
        assertTrue(top(map, -1440, -760) >= MistwoodsMist.TOP_Y - 3);
        // At the industrial wall, which stands to about y 90, a few blocks over the wall; higher with every
        // block into the woods, gently at the wall, so that it is no cliff from below, and steeper further in.
        int atWall = top(map, -1634, -560);
        assertTrue(atWall > 85 && atWall < 100, "at the wall " + atWall);
        int near = top(map, -1605, -560);
        int further = top(map, -1575, -560);
        assertTrue(near > atWall + 5 && further > near + 10, atWall + " " + near + " " + further);
        assertTrue(further - near > near - atWall, "steeper further in");
        assertTrue(further < MistwoodsMist.TOP_Y);
        // Beside the citadel it does not stand high over the wall: it used to, by 50 to 60 blocks, where the
        // citadel's height was carried onto the wall.
        int beside = top(map, -1634, -620);
        assertTrue(beside > 85 && beside < 125, "beside the citadel " + beside);
        // Nowhere above the top the shader and the box are built on.
        for (int z = 0; z < MistwoodsMist.MAP_SIZE_Z; z++) {
            for (int x = 0; x < MistwoodsMist.MAP_SIZE_X; x++) {
                assertTrue((map.getRGB(x, z) >> 16 & 0xFF) <= MistwoodsMist.TOP_Y, x + " " + z);
            }
        }
    }

    @Test
    void mistSpillsOverTheIndustrialWallAndSinksBehindIt() throws IOException {
        BufferedImage map = map();
        // Inside the woods nothing is spilt mist; within 30 blocks of a wall the map tells how near it is, for
        // the billows to be damped by.
        assertEquals(0, spilt(map, -1605, -560));
        assertEquals(0, spilt(map, -1305, -686));
        assertEquals(0, green(map, -1305, -686));
        assertTrue(green(map, -1634, -560) > 40 && green(map, -1634, -560) <= 64);
        assertEquals(0, spilt(map, -1634, -560));
        // Behind the wall it is: further from the wall with every block, lower and thinner.
        int[] behind = {-1645, -1655, -1660};
        for (int i = 0; i < behind.length; i++) {
            assertTrue(spilt(map, behind[i], -560) > 0, "at x " + behind[i]);
            assertTrue(outline(map, behind[i], -560) > 0, "at x " + behind[i]);
            if (i == 0) continue;
            assertTrue(spilt(map, behind[i], -560) > spilt(map, behind[i - 1], -560));
            assertTrue(top(map, behind[i], -560) < top(map, behind[i - 1], -560));
            assertTrue(outline(map, behind[i], -560) < outline(map, behind[i - 1], -560));
        }
        assertTrue(top(map, behind[0], -560) < top(map, -1634, -560), "lower than at the wall");
        // Beside the citadel nothing goes over the wall: the mistfall there is a later step.
        assertEquals(0, spilt(map, -1645, -620));
        assertEquals(0, outline(map, -1645, -620));
        // Hyloch stands higher than its wall: the mist piles up against it and none goes over, nor through
        // the castle north of Aldwell, nor over the open bank between that castle and the towers beside the
        // citadel. It does go through the gap between those towers, into Highlands Gate, a stretch placed
        // by hand.
        assertEquals(0, spilt(map, -1210, -945));
        assertEquals(0, spilt(map, -1300, -890));
        assertEquals(0, outline(map, -1300, -890));
        assertEquals(0, outline(map, -1350, -875));
        assertTrue(spilt(map, -1398, -860) > 0 && outline(map, -1398, -860) > 150);
        assertTrue(outline(map, -1398, -885) < outline(map, -1398, -860));
        assertTrue(top(map, -1398, -885) < top(map, -1398, -856) - 15, "it comes down past the gap");
        String source = EffectProgram.source(new MistwoodsMist().shader());
        assertTrue(source.contains("float past = clamp((map.g - CALM_SHARE) / (1.0 - CALM_SHARE), 0.0, 1.0);"));
        assertTrue(source.contains("float spilt = smoothstep(0.0, 0.08, past);"));
        assertTrue(source.contains("const float CALM_SHARE = 0.25;"));
    }

    @Test
    void spiltMistHasNoSideAndClearAirKnowsHowFarTheMistIs() throws IOException {
        BufferedImage map = map();
        // The mist that goes between the two towers beside the citadel is densest in the middle of the gap
        // and all but gone at its sides, where it used to end in a cut at half its density.
        int middle = outline(map, -1398, -868);
        assertTrue(middle > 120, "middle " + middle);
        assertTrue(outline(map, -1402, -868) > 0 && outline(map, -1402, -868) < middle * 2 / 3, "thinner at its west side");
        assertTrue(outline(map, -1393, -868) > 0 && outline(map, -1393, -868) < middle * 2 / 3, "thinner at its east side");
        assertTrue(outline(map, -1408, -868) < 25);
        // A column outside the mist holds its distance from it in half blocks, rounded down and never more
        // than is true; a column in the mist holds 0. The shader's step through clear air is built on it.
        assertEquals(0, clear(map, -1398, -868));
        assertEquals(0, clear(map, -1305, -686));
        for (int[] at : new int[][] {{-1300, -890}, {-1231, -1033}, {-1700, -620}, {-1210, -945}}) {
            int stored = clear(map, at[0], at[1]);
            assertTrue(stored > 0, at[0] + " " + at[1]);
            double nearest = Double.MAX_VALUE;
            for (int z = MistwoodsMist.MAP_MIN_Z; z < MistwoodsMist.MAP_MIN_Z + MistwoodsMist.MAP_SIZE_Z; z++) {
                for (int x = MistwoodsMist.MAP_MIN_X; x < MistwoodsMist.MAP_MIN_X + MistwoodsMist.MAP_SIZE_X; x++) {
                    if (outline(map, x, z) > 0) nearest = Math.min(nearest, Math.hypot(x - at[0], z - at[1]));
                }
            }
            // The shader takes 0.9 of it, for the 6% that distances counted in steps of 3 and 4 can be over by.
            assertTrue(0.9 * stored / 2.0 <= nearest, stored + " for " + nearest);
            assertTrue(stored / 2.0 >= Math.min(0.9 * nearest, 126), stored + " for " + nearest);
        }
        String source = EffectProgram.source(new MistwoodsMist().shader());
        assertTrue(source.contains("-FUZZ - max(0.9 * map.b * 127.5 - 2.0, 0.0) / 1.4"));
        assertTrue(source.contains("clamp(-0.7 * (here.z + higher + FUZZ) / climb,"));
        assertTrue(source.contains("float climb = max(abs(dir.y), 0.5);"));
    }

    @Test
    void boxHoldsTheMistAndItsBillows() {
        WorldEffect.Bounds box = new MistwoodsMist().bounds();
        assertEquals(MistwoodsMist.FLOOR_Y, box.minY());
        assertEquals(MistwoodsMist.TOP_Y + MistwoodsMist.RISE, box.maxY());
        // The mist runs on past the map's south side, over the wall to the wastelands (about z -425) and a
        // little into them: no player can get there. On the other sides it ends on the map.
        assertEquals(MistwoodsMist.MAP_MIN_Z + MistwoodsMist.MAP_SIZE_Z + MistwoodsMist.SKIRT, box.maxZ());
        assertTrue(box.maxZ() > -425);
        assertEquals(MistwoodsMist.MAP_MIN_X, box.minX());
        assertEquals(MistwoodsMist.MAP_MIN_Z, box.minZ());
    }

    @Test
    void mistEndsOnTheMapExceptInTheSouth() throws IOException {
        BufferedImage map = map();
        boolean south = false;
        for (int x = 0; x < MistwoodsMist.MAP_SIZE_X; x++) {
            assertEquals(0, map.getRGB(x, 0) >>> 24, "north, x " + x);
            south |= map.getRGB(x, MistwoodsMist.MAP_SIZE_Z - 1) >>> 24 == 255;
        }
        for (int z = 0; z < MistwoodsMist.MAP_SIZE_Z; z++) {
            assertEquals(0, map.getRGB(0, z) >>> 24, "west, z " + z);
            assertEquals(0, map.getRGB(MistwoodsMist.MAP_SIZE_X - 1, z) >>> 24, "east, z " + z);
        }
        assertTrue(south, "the mist reaches the map's south side, and the shader runs it on from there");
    }

    @Test
    void inRangeFromTheWoodsAndTheLandAroundThem() {
        MistwoodsMist mist = new MistwoodsMist();
        assertTrue(mist.inRange(-1305, 60, -686), "Aldwell");
        assertTrue(mist.inRange(-1231, 150, -1033), "Fort Tericen");
        assertTrue(mist.inRange(-1620, 250, -830), "the citadel");
        assertTrue(mist.inRange(MistwoodsMist.MAP_MIN_X - 1300, 150, -700));
        assertFalse(mist.inRange(MistwoodsMist.MAP_MIN_X - MistwoodsMist.REACH - 5, 150, -700));
        assertTrue(mist.maxViewDistance() >= MistwoodsMist.REACH);
    }

    @Test
    void shownWithTheMainMapTerrainAroundIt() {
        MistwoodsMist mist = new MistwoodsMist();
        VisibilitySnapshot main = new VisibilitySnapshot("play.wynncraft.com", OVERWORLD, MaskMode.MAIN,
                RegionPolicy.mask(MaskMode.MAIN), 1);
        VisibilitySnapshot light = new VisibilitySnapshot("play.wynncraft.com", OVERWORLD, MaskMode.LIGHT,
                RegionPolicy.mask(MaskMode.LIGHT), 1);
        assertTrue(EffectRegion.shows(main, true, OVERWORLD, -1231, -1033, mist.anchorX(), mist.anchorZ()));
        assertFalse(EffectRegion.shows(light, true, OVERWORLD, -1231, -1033, mist.anchorX(), mist.anchorZ()));
        // The anchor is on the map.
        assertTrue(mist.anchorX() > MistwoodsMist.MAP_MIN_X
                && mist.anchorX() < MistwoodsMist.MAP_MIN_X + MistwoodsMist.MAP_SIZE_X);
        assertTrue(mist.anchorZ() > MistwoodsMist.MAP_MIN_Z
                && mist.anchorZ() < MistwoodsMist.MAP_MIN_Z + MistwoodsMist.MAP_SIZE_Z);
    }

    @Test
    void goesOutAsABiomesFogComesOn() {
        // The game's default fog ends at 1024 blocks; a biome with a fog of its own ends it far nearer.
        assertEquals(0f, MistwoodsMist.fogTarget(1024));
        assertEquals(1f, MistwoodsMist.fogTarget(96));
        assertEquals(1f, MistwoodsMist.fogTarget(MistwoodsMist.FOG_NEAR - 1));
        assertEquals(0f, MistwoodsMist.fogTarget(MistwoodsMist.FOG_NEAR));
        // It goes evenly, not in one frame, and gets there.
        assertEquals(0.3f, MistwoodsMist.ease(0.3f, 1, 0));
        assertEquals(1 - Math.exp(-1), MistwoodsMist.ease(0, 1, MistwoodsMist.FOG_EASE), 1e-6);
        assertEquals(1f, MistwoodsMist.ease(0, 1, 60), 1e-6);
        assertEquals(1f, MistwoodsMist.ease(0, 1, Double.MAX_VALUE));
        assertEquals(0f, MistwoodsMist.ease(1, 0, Double.MAX_VALUE));
        String source = EffectProgram.source(new MistwoodsMist().shader());
        assertTrue(source.contains("uniform float uBiomeFog;"));
        assertTrue(source.contains("float shown = 1.0 - uBiomeFog;"));
        assertTrue(source.contains("if (shown <= 0.004) return;"));
    }

    private static BufferedImage map() throws IOException {
        try (InputStream in = MistwoodsMist.class.getResourceAsStream(
                "/assets/wynnvista/textures/effects/" + MistwoodsMist.MAP)) {
            assertNotNull(in, "the map is shipped with the mod");
            return ImageIO.read(in);
        }
    }

    private static int texel(BufferedImage map, int x, int z) {
        return map.getRGB(x - MistwoodsMist.MAP_MIN_X, z - MistwoodsMist.MAP_MIN_Z);
    }

    /** Red: the height of the mist's top over a block column. */
    private static int top(BufferedImage map, int x, int z) {
        return texel(map, x, z) >> 16 & 0xFF;
    }

    /** Green: up to 64 how near a wall is, inside the woods; above it how far past a wall the mist has spilt. */
    private static int green(BufferedImage map, int x, int z) {
        return texel(map, x, z) >> 8 & 0xFF;
    }

    /** How far past a wall the column's mist has spilt, 0 inside the woods. */
    private static int spilt(BufferedImage map, int x, int z) {
        return Math.max(green(map, x, z) - 64, 0);
    }

    /** Alpha: the mist's outline, 255 where there is all of it. */
    private static int clear(BufferedImage map, int x, int z) {
        return map.getRGB(x - MistwoodsMist.MAP_MIN_X, z - MistwoodsMist.MAP_MIN_Z) & 0xFF;
    }

    private static int outline(BufferedImage map, int x, int z) {
        return texel(map, x, z) >>> 24;
    }
}
