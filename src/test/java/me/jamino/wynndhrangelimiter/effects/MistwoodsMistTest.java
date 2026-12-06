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
        // A mistfall's patterns run with it: a whole number of repeats where they are read at once, half and
        // twice that speed, and the fraying that tumbles down its face.
        for (String whole : new String[] {"const vec2 WIND = vec2(-3.0, 1.0);", "const float CHURN = 12.0;",
                "const float RUN = 100.0;", "const float TUMBLE = 300.0;",
                "float when = age / 64.0 - RUN * uPhase;", "y * 16.0 / PERIOD + TUMBLE * uPhase",
                "float lift = y / PERIOD - CHURN * uPhase / 8.0;"}) {
            assertTrue(source.contains(whole), whole);
        }
        String[] uses = source.split("when \\*");
        assertTrue(uses.length > 4);
        for (int i = 1; i < uses.length; i++) {
            assertTrue(uses[i].startsWith(" 0.5 ") || uses[i].startsWith(" 2.0)"), "a pattern at" + uses[i].substring(0, 5) + " times the run");
        }
        // Along the wall they repeat a whole number of times in one repeat of the noise's place, which jumps
        // by one when the camera passes x 0 or z 0.
        assertTrue(source.contains("const float STRAND = 4.0;"));
        assertTrue(source.contains("vec2 across = (uNoiseOrigin + p.xz) / (32.0 * STRAND);"));
        assertEquals(0, MistwoodsMist.NOISE_PERIOD % (32 * 4 * 2));
        // One repeat of those patterns is 64 seconds of a cycle of 6400.
        assertEquals(6400.0, MistwoodsMist.CYCLE_TICKS / 20.0);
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
        // Two tiles, the pools' under the mist's.
        assertEquals(2 * MistwoodsMist.MAP_SIZE_Z, map.getHeight());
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
        // At the industrial wall's mistfall, whose walkway is at y 73 to 75, a few blocks over the walkway
        // and about as high as the chain-link fence that stands on it to y 79, which is no wall to the mist;
        // higher with every block into the woods, past the level stretch behind the fall.
        int atWall = top(map, -1630, -560);
        assertTrue(atWall >= 78 && atWall <= 81, "at the wall " + atWall);
        assertTrue(Math.abs(top(map, -1620, -560) - atWall) <= 2, "level behind the fall");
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
        assertTrue(green(map, -1630, -560) > 40 && green(map, -1630, -560) <= 64);
        assertEquals(0, spilt(map, -1630, -560));
        // Where mist goes over, the line runs along the walkway's edge on the woods' side, at x -1632, so
        // that the blocks over which a fall is level are the walkway: the fence, at x -1638, is 6 blocks
        // past it, and the mist is level to 7.
        assertEquals(6, blocksPast(map, -1638, -546), 1);
        assertTrue(EffectProgram.source(new MistwoodsMist().shader()).contains("const float LIP = 7.0;"));
        // Behind the wall it is: further from the wall with every block, lower and thinner.
        // It ends some 25 blocks past the line, at the foot of the wall's face (38 until 2026-12-03: its far end
        // lay under a house).
        int[] behind = {-1645, -1650, -1655};
        assertEquals(0, outline(map, -1665, -560));
        for (int i = 0; i < behind.length; i++) {
            assertTrue(spilt(map, behind[i], -560) > 0, "at x " + behind[i]);
            assertTrue(outline(map, behind[i], -560) > 0, "at x " + behind[i]);
            if (i == 0) continue;
            assertTrue(spilt(map, behind[i], -560) > spilt(map, behind[i - 1], -560));
            assertTrue(top(map, behind[i], -560) < top(map, behind[i - 1], -560));
            assertTrue(outline(map, behind[i], -560) < outline(map, behind[i - 1], -560));
        }
        assertTrue(top(map, behind[0], -560) < top(map, -1630, -560), "lower than at the wall");
        // That stretch, the high wall from z -572 south to the bend, is the industrial wall's mistfall: the
        // mist lies on the walkway there, to y 77. North of it, beside the citadel, is Timasca's main gate,
        // which stays clear: nothing goes over.
        assertTrue(top(map, -1634, -545) >= 78 && top(map, -1634, -545) <= 81, "over the wall " + top(map, -1634, -545));
        assertTrue(outline(map, -1645, -545) > 160);
        // The fall runs on to the wall's corner at the bend, z -508, as deep on the wall there as along it,
        // and not onto the house on stilts 25 blocks from the wall, whose roof is at y 89: what lies there
        // lies on the ground under it.
        assertTrue(outline(map, -1645, -512) > 160, "at the wall's end " + outline(map, -1645, -512));
        assertEquals(lip(map, -1650, -545), lip(map, -1650, -512), 1);
        assertTrue(top(map, -1662, -510) < 60, "at the house " + top(map, -1662, -510));
        for (int z = -630; z <= -590; z += 10) {
            assertTrue(outline(map, -1645, z) <= 1, "at z " + z);
            assertTrue(outline(map, -1660, z) <= 1, "at z " + z);
        }
        // Hyloch stands higher than its wall: the mist piles up against it and none goes over by itself, nor
        // through the castle north of Aldwell. It does go over at three stretches placed by hand, Hyloch's
        // mistfalls: through the gate between the towers beside the citadel, into Highlands Gate; over the
        // bank east of those towers; and over the wall east of the castle, down to ground 10 blocks lower.
        assertEquals(0, outline(map, -1300, -890));
        assertEquals(0, outline(map, -1250, -960));
        assertTrue(spilt(map, -1350, -868) > 0 && outline(map, -1350, -868) > 150);
        assertTrue(outline(map, -1350, -880) > 0 && outline(map, -1350, -880) < outline(map, -1350, -868));
        assertTrue(spilt(map, -1200, -940) > 0 && outline(map, -1200, -940) > 150);
        assertTrue(outline(map, -1200, -965) > 0 && outline(map, -1200, -965) < outline(map, -1200, -940));
        assertTrue(top(map, -1200, -965) < top(map, -1200, -940) - 5, "it comes down behind the wall");
        assertTrue(spilt(map, -1398, -860) > 0 && outline(map, -1398, -860) > 150);
        assertTrue(outline(map, -1398, -885) < outline(map, -1398, -860));
        // Through the gate it goes over the arch between the towers, at y 77, not at the towers' height.
        assertEquals(80, lip(map, -1398, -870));
        assertTrue(top(map, -1398, -856) <= 80 && top(map, -1398, -885) < top(map, -1398, -856));
        // A fall draws the mist down around itself only: against the citadel, 100 blocks from the gate, it
        // stands as high as ever.
        assertTrue(top(map, -1398, -830) <= 83 && top(map, -1440, -760) >= MistwoodsMist.TOP_Y - 3);
        String source = EffectProgram.source(new MistwoodsMist().shader());
        assertTrue(source.contains("float gone = FALL_FAR * clamp((map.g - CALM_SHARE) / (1.0 - CALM_SHARE), 0.0, 1.0);"));
        assertTrue(source.contains("float spilt = smoothstep(0.0, LIP, gone);"));
        assertTrue(source.contains("const float CALM_SHARE = 0.25;"));
    }

    @Test
    void mapGivesAMistfallItsLipAndTheBlocksPastTheWall() throws IOException {
        BufferedImage map = map();
        // Past a wall the green channel counts blocks from the wall, full at 96 (MIST_SPILL_FAR in
        // mask_tool.py): behind the industrial wall, whose line runs at about x -1632 there, and behind the wall
        // east of the castle north of Aldwell, at z -931.
        String source = EffectProgram.source(new MistwoodsMist().shader());
        assertTrue(source.contains("const float FALL_FAR = 96.0;"));
        assertEquals(13, blocksPast(map, -1645, -560), 1.5);
        assertEquals(23, blocksPast(map, -1655, -560), 1.5);
        assertEquals(23, blocksPast(map, -1655, -545), 2);
        assertEquals(34, blocksPast(map, -1200, -965), 2);
        // The second tile's alpha is the height the mist came over the wall at: what its top is at the wall,
        // the same all the way down the fall, and a few blocks over the wall's walkway, about as high as
        // the fence on it.
        for (int x = -1670; x <= -1645; x += 5) {
            assertEquals(top(map, -1634, -545), lip(map, x, -545), 2, "at x " + x);
        }
        assertTrue(lip(map, -1650, -545) >= 78 && lip(map, -1650, -545) <= 81, "lip " + lip(map, -1650, -545));
        // The fall is thin on the wall and turns to spray as it comes down.
        assertTrue(source.contains("const float LIP_DENSE = 4.0;"));
        // What is under the face of a fall is falling mist, also where the map laid mist on a wall's face.
        assertTrue(source.contains("float inFall = max(smoothstep(-2.0, 2.0, falling - bank), 1.0 - smoothstep(0.0, FOOT, foot));"));
        // The pool on the wall is not thinned around a camera that is above it.
        assertTrue(source.contains("mix(LIP_NEAR, 2.5, smoothstep(1.0, LIP_ABOVE, uCameraY - lip))"));
        assertTrue(source.contains("spray = inFall * smoothstep(SPRAY_FROM, SPRAY_FULL, drop);"));
        // The spray stays by the wall: some 10 blocks out, where it was 14.
        assertTrue(source.contains("const float SPRAY_OUT = 0.2;"));
        assertTrue(source.contains("const float SPRAY_SKIN = 1.6;"));
        assertTrue(source.contains("billows *= 1.0 - POOL_FLAT * pooled;"));
        // The map's top past a wall is what lies on the ground there, under the lip: the fall between the two
        // is the shader's, which keeps it level over the wall and lets it plunge behind.
        assertTrue(top(map, -1655, -545) < lip(map, -1655, -545) - 20);
        assertTrue(top(map, -1200, -965) < lip(map, -1200, -965) - 8);
        assertTrue(source.contains("face = lip - beyond * beyond / (2.0 * PLUNGE);"));
        assertTrue(source.contains("top = max(lying, face);"));
        // Its depth is a distance and is sharpened, and the march's step allows for both.
        assertTrue(source.contains("slack = max(-under - FUZZ, 0.0) * (1.0 - 0.5 / sharp) * spilt;"));
    }

    @Test
    void gatesMistfallFansOutBehindTheTowers() throws IOException {
        BufferedImage map = map();
        // Between the towers, which are some 30 blocks deep, it is as wide as the gate: none beside it.
        assertTrue(outline(map, -1398, -868) > 120);
        assertTrue(outline(map, -1380, -862) < 25);
        assertEquals(0, outline(map, -1425, -868));
        // Behind them it is wider than the gate, on both sides, and thinner there than in its middle.
        assertTrue(outline(map, -1380, -900) > 0 && outline(map, -1420, -900) > 0);
        assertTrue(outline(map, -1380, -900) < outline(map, -1398, -900));
        assertTrue(outline(map, -1420, -900) < outline(map, -1398, -900));
        // It ends: it does not run on down the road as a chute.
        assertEquals(0, outline(map, -1398, -960));
        assertEquals(0, outline(map, -1440, -930));
    }

    @Test
    void mistpoolsLieOnTheGroundPastTheBorders() throws IOException {
        BufferedImage map = map();
        // At the foot of the gate's mistfall, on the road, and on past the end of the fall; less further off.
        assertEquals(255, pool(map, -1398, -885));
        assertTrue(pool(map, -1398, -960) > 0 && pool(map, -1398, -960) < 100);
        // At the foot of Hyloch's other two mistfalls, and on past their ends.
        assertEquals(255, pool(map, -1350, -868));
        assertTrue(pool(map, -1350, -900) > 100);
        assertTrue(pool(map, -1200, -990) > 100);
        assertEquals(0, pool(map, -1200, -1010));
        // Hardly any in Timasca, which is built up to the wall: none at its main gate, none far behind the
        // mistfall.
        for (int z = -640; z <= -580; z += 10) {
            for (int x = -1720; x <= -1640; x += 10) assertEquals(0, pool(map, x, z), x + " " + z);
        }
        assertEquals(0, pool(map, -1700, -545));
        // East of the castle at the east end of Hyloch's wall the woods end without a wall, and the mist
        // itself feeds a pool: on the lawn north of the castle, less further from the mist, none under it.
        assertTrue(pool(map, -1105, -1005) > 100, "on the lawn " + pool(map, -1105, -1005));
        assertTrue(pool(map, -1115, -1022) > 0 && pool(map, -1115, -1022) < pool(map, -1105, -1005));
        assertEquals(0, pool(map, -1140, -1030));
        assertEquals(0, pool(map, -1080, -960));
        // None inside the woods, none far from where mist comes over.
        assertEquals(0, pool(map, -1305, -686));
        assertEquals(0, pool(map, -1605, -560));
        assertEquals(0, pool(map, -1231, -1033));
        // Where there is a pool the tile holds the ground it lies on, nowhere below the effect's box: the
        // road at the gate is at about y 65.
        assertTrue(Math.abs(ground(map, -1398, -885) - 66) <= 2, "at the gate " + ground(map, -1398, -885));
        for (int z = MistwoodsMist.MAP_MIN_Z; z < MistwoodsMist.MAP_MIN_Z + MistwoodsMist.MAP_SIZE_Z; z++) {
            for (int x = MistwoodsMist.MAP_MIN_X; x < MistwoodsMist.MAP_MIN_X + MistwoodsMist.MAP_SIZE_X; x++) {
                if (pool(map, x, z) > 0) assertTrue(ground(map, x, z) >= MistwoodsMist.FLOOR_Y, x + " " + z);
            }
        }
        String source = EffectProgram.source(new MistwoodsMist().shader());
        assertTrue(source.contains("return textureLod(uTerrainMap, inside / vec2(uMap.z, 2.0 * uMap.w), 0.0);"));
        assertTrue(source.contains("textureLod(uTerrainMap, vec2(inside.x, inside.y + uMap.w) / vec2(uMap.z, 2.0 * uMap.w), 0.0).rgb;"));
        assertTrue(source.contains("const float POOL_DRIFT = 8.0;"));
    }

    @Test
    void spiltMistHasNoSideAndClearAirKnowsHowFarTheMistIs() throws IOException {
        BufferedImage map = map();
        // The mist that goes between the two towers beside the citadel is densest in the middle of the gate
        // and thin at its sides, where it used to end in a cut at half its density.
        int middle = outline(map, -1398, -868);
        assertTrue(middle > 120, "middle " + middle);
        assertTrue(outline(map, -1406, -868) > 0 && outline(map, -1406, -868) < middle / 2, "thinner at its west side");
        assertTrue(outline(map, -1391, -868) > 0 && outline(map, -1391, -868) < middle / 2, "thinner at its east side");
        assertTrue(outline(map, -1410, -862) < 25);
        // A column outside the mist holds its distance from it in half blocks, rounded down and never more
        // than is true. The shader's step through clear air is built on it, read from the column's own texel.
        // A column of spilt mist, or in the woods within 72 blocks of a wall, holds the rest of its top's
        // height over whole blocks there: so a sloping top is no flight of steps a block high, each of which
        // was a line on the smooth mist past a wall and behind it. A column deep in the woods, or with next
        // to no mist, holds 0: no texel read as a distance holds a height.
        assertEquals(0, clear(map, -1305, -686));
        int rests = 0;
        for (int z = MistwoodsMist.MAP_MIN_Z; z < MistwoodsMist.MAP_MIN_Z + MistwoodsMist.MAP_SIZE_Z; z++) {
            for (int x = MistwoodsMist.MAP_MIN_X; x < MistwoodsMist.MAP_MIN_X + MistwoodsMist.MAP_SIZE_X; x++) {
                if (outline(map, x, z) > 0 && outline(map, x, z) < 8) assertEquals(0, clear(map, x, z), x + " " + z);
                if (outline(map, x, z) >= 8 && x < -1634 && z > -572 && z < -509 && clear(map, x, z) % 255 != 0) rests++;
            }
        }
        assertTrue(rests > 500, "spilt columns at the industrial wall with a height between whole blocks: " + rests);
        assertTrue(EffectProgram.source(new MistwoodsMist().shader()).contains("float top = map.r * 255.0 + map.b;"));
        for (int[] at : new int[][] {{-1290, -910}, {-1231, -1033}, {-1700, -620}, {-1250, -960}}) {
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
        assertTrue(source.contains("-FUZZ - max(0.9 * texelFetch(uTerrainMap, texel, 0).b * 127.5 - 2.0, 0.0) / 1.4"));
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
        assertTrue(source.contains("uniform float uInBiomeFog;"));
        assertTrue(source.contains("float shown = 1.0 - uInBiomeFog;"));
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

    /** Red: the height of the mist's top over a block column, with the rest of it, in blue, where the map has it. */
    private static int top(BufferedImage map, int x, int z) {
        return (int) Math.round((texel(map, x, z) >> 16 & 0xFF) + (outline(map, x, z) >= 8 ? clear(map, x, z) / 255.0 : 0));
    }

    /** Green: up to 64 how near a wall is, inside the woods; above it how far past a wall the mist has spilt. */
    private static int green(BufferedImage map, int x, int z) {
        return texel(map, x, z) >> 8 & 0xFF;
    }

    /** How far past a wall the column's mist has spilt, 0 inside the woods. */
    private static int spilt(BufferedImage map, int x, int z) {
        return Math.max(green(map, x, z) - 64, 0);
    }

    /** Blocks past a wall the column's spilt mist is, from the green channel. */
    private static double blocksPast(BufferedImage map, int x, int z) {
        return spilt(map, x, z) / 191.0 * 96;
    }

    /** The second tile's alpha: the height mist came over the nearest wall at. */
    private static int lip(BufferedImage map, int x, int z) {
        return map.getRGB(x - MistwoodsMist.MAP_MIN_X, z - MistwoodsMist.MAP_MIN_Z + MistwoodsMist.MAP_SIZE_Z) >>> 24;
    }

    /** The second tile's green: how much of a mistpool lies on a block column. */
    private static int pool(BufferedImage map, int x, int z) {
        return map.getRGB(x - MistwoodsMist.MAP_MIN_X, z - MistwoodsMist.MAP_MIN_Z + MistwoodsMist.MAP_SIZE_Z) >> 8 & 0xFF;
    }

    /** The second tile's red: the height of the ground a mistpool lies on. */
    private static int ground(BufferedImage map, int x, int z) {
        return map.getRGB(x - MistwoodsMist.MAP_MIN_X, z - MistwoodsMist.MAP_MIN_Z + MistwoodsMist.MAP_SIZE_Z) >> 16 & 0xFF;
    }

    /** Blue: outside the mist the half blocks to it, in it the rest of the top's height where the map has it, of 255. */
    private static int clear(BufferedImage map, int x, int z) {
        return map.getRGB(x - MistwoodsMist.MAP_MIN_X, z - MistwoodsMist.MAP_MIN_Z) & 0xFF;
    }

    private static int outline(BufferedImage map, int x, int z) {
        return texel(map, x, z) >>> 24;
    }
}
