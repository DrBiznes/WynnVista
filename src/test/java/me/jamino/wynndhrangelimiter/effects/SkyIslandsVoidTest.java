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

class SkyIslandsVoidTest {
    private static final String OVERWORLD = "minecraft:overworld";

    @Test
    void skyIsBakedInLayersTheShaderReadsOneTexelOf() {
        SkyIslandsVoid effect = new SkyIslandsVoid();
        String shader = EffectProgram.source(effect.shader());
        String bake = EffectProgram.source(SkyIslandsVoid.SKY.shader());
        assertEquals(SkyIslandsVoid.SKY, SkyIslandsVoid.sky(SkyIslandsVoid.ALL_ON));
        assertFalse(effect.halfResolution(), "the art's pixels stay sharp");
        assertEquals(java.util.List.of(SkyIslandsVoid.GAS, SkyIslandsVoid.STARS, SkyIslandsVoid.VEIL,
                SkyIslandsVoid.BANKS, SkyIslandsVoid.ISLANDS, SkyIslandsVoid.CLOUDS), effect.options());
        // The clouds switch is for the square clouds, a pass of their own; the banks have a switch of their own.
        assertFalse(shader.contains("uClouds") || bake.contains("uClouds"));
        assertTrue(shader.contains("layerAt(2, dir") && shader.contains("layerAt(3, dir"));
        assertTrue(bake.contains("else if (layer == 2) fragColor = banks("));
        // The bake and the shader agree on the layout: every layer stacked, a texel per pixel of the art.
        String shape = EffectProgram.source("sky_islands_void_shape.glsl");
        assertTrue(shader.contains(shape) && bake.contains(shape));
        assertTrue(shape.contains("const int LAYERS = " + SkyIslandsVoid.LAYERS + ";"));
        assertTrue(shape.contains("const int TEXELS = " + SkyIslandsVoid.TEXELS + ";"));
        assertTrue(shape.contains("const float PERIOD = " + (int) SkyIslandsVoid.NOISE_PERIOD + ".0;"));
        assertEquals(SkyIslandsVoid.TEXELS, SkyIslandsVoid.SKY.width());
        assertEquals(SkyIslandsVoid.TEXELS * (SkyIslandsVoid.LAYERS + 1), SkyIslandsVoid.SKY.height(), "and the islands");
        assertTrue(shape.contains("const int ISLE_LAYER = LAYERS;"));
        assertTrue(shader.contains("uniform sampler2D uBake;"));
        assertTrue(shader.contains("texelFetch(uBake"));
        assertFalse(shader.contains("#include") || bake.contains("#include"));
        // Each layer repeats within one repeat of the camera's wrapped place, so it has no seam.
        String cells = shape.substring(shape.indexOf("LAYER_CELL[LAYERS] = float[]("));
        cells = cells.substring(cells.indexOf('(') + 1, cells.indexOf(')'));
        for (String cell : cells.split(",")) {
            double repeat = SkyIslandsVoid.TEXELS * Double.parseDouble(cell.trim());
            assertEquals(0, SkyIslandsVoid.NOISE_PERIOD % repeat, cell);
        }
    }

    @Test
    void aPartSwitchedOffIsLeftOutOfTheBake() {
        int all = SkyIslandsVoid.ALL_ON;
        int isle = SkyIslandsVoid.ISLE_LAYER;
        // With every part on, every layer is in the bake in its own order.
        for (int layer = 0; layer <= isle; layer++) assertEquals(layer, SkyIslandsVoid.row(layer, all));
        // A layer that is off has no band, and those above it move down so there is no gap.
        int noVeil = all & ~SkyIslandsVoid.VEIL_ON;
        assertEquals(-1, SkyIslandsVoid.row(1, noVeil));
        assertEquals(1, SkyIslandsVoid.row(2, noVeil));
        assertEquals(3, SkyIslandsVoid.row(isle, noVeil));
        assertEquals(SkyIslandsVoid.TEXELS * 4, SkyIslandsVoid.sky(noVeil).height());
        int noBanks = all & ~SkyIslandsVoid.BANKS_ON;
        assertEquals(-1, SkyIslandsVoid.row(2, noBanks));
        assertEquals(-1, SkyIslandsVoid.row(3, noBanks));
        assertEquals(2, SkyIslandsVoid.row(isle, noBanks));
        assertEquals(-1, SkyIslandsVoid.row(isle, all & ~SkyIslandsVoid.ISLANDS_ON));
        // With all of them off only the deep sky is baked, which is always drawn.
        int deepOnly = SkyIslandsVoid.GAS_ON | SkyIslandsVoid.STARS_ON;
        assertEquals(0, SkyIslandsVoid.row(0, 0));
        assertEquals(SkyIslandsVoid.TEXELS, SkyIslandsVoid.sky(deepOnly).height());
        assertEquals(SkyIslandsVoid.sky(deepOnly), SkyIslandsVoid.sky(0), "the gas and stars are not layers");
        assertEquals(SkyIslandsVoid.SKY.shader(), SkyIslandsVoid.sky(0).shader());
        assertEquals(SkyIslandsVoid.SLICES, SkyIslandsVoid.sky(0).slices());
        // The shaders read a layer from the band the bake put it in, and skip a part that is off.
        String shader = EffectProgram.source(new SkyIslandsVoid().shader());
        String bake = EffectProgram.source(SkyIslandsVoid.SKY.shader());
        assertTrue(shader.contains("int row = bakeRow(layer) * TEXELS;"));
        assertTrue(shader.contains("bakeRow(ISLE_LAYER) * TEXELS"));
        assertFalse(shader.contains("layer * TEXELS") || shader.contains("ISLE_LAYER * TEXELS"));
        assertTrue(bake.contains("if (bakeRow(i) == band) layer = i;"));
        assertTrue(bake.contains("if (uGas > 0.5) {") && bake.contains("uStars > 0.5"));
    }

    @Test
    void squareCloudsAreAPassOfTheirOwnSwitchedByTheVoid() {
        SkyIslandsVoidClouds clouds = new SkyIslandsVoidClouds();
        // Drawn right after the void, over it, with no switch of its own on the config tab.
        java.util.List<WorldEffect> sky = EffectAreas.SKY_ISLANDS.effects();
        assertEquals(sky.indexOf(sky.stream().filter(e -> e instanceof SkyIslandsVoid).findFirst().orElseThrow()) + 1,
                sky.indexOf(sky.stream().filter(e -> e instanceof SkyIslandsVoidClouds).findFirst().orElseThrow()));
        assertFalse(clouds.listed());
        assertEquals(SkyIslandsVoidClouds.COVER, clouds.bake());
        assertFalse(clouds.halfResolution(), "the cuboids' edges stay sharp");
        // Its bake and shader agree on the lattice, and the walk reads the bake.
        String shader = EffectProgram.source(clouds.shader());
        String bake = EffectProgram.source(SkyIslandsVoidClouds.COVER.shader());
        String lattice = EffectProgram.source("sky_islands_void_clouds_lattice.glsl");
        assertTrue(shader.contains(lattice) && bake.contains(lattice));
        assertTrue(shader.contains("texelFetch(uBake"));
        assertTrue(EffectProgram.source("sky_islands_void_clouds_shape.glsl")
                .contains("const float PERIOD = " + (int) SkyIslandsVoidClouds.NOISE_PERIOD + ".0;"));
        assertEquals(SkyIslandsVoidClouds.NOISE_PERIOD / 8, SkyIslandsVoidClouds.COVER.width());
        assertTrue(clouds.bounds().minY() <= 0 && clouds.bounds().maxY() >= 20);
    }

    @Test
    void terrainMapMatchesTheBoxItIsPlacedOn() throws IOException {
        try (InputStream in = SkyIslandsVoid.class.getResourceAsStream(
                "/assets/wynnvista/textures/effects/" + SkyIslandsVoid.MAP)) {
            assertNotNull(in, "the reduced map is shipped with the mod");
            BufferedImage map = ImageIO.read(in);
            assertEquals(SkyIslandsVoid.MAP_SIZE_X, map.getWidth());
            assertEquals(SkyIslandsVoid.MAP_SIZE_Z, map.getHeight());
            // The middle of the widest gap between the islands: no block (green 255), nothing lit from below (red 0), and
            // some way from the nearest island (blue, quarter blocks).
            int voidTexel = texel(map, 1313, -4393);
            assertEquals(0, voidTexel >> 16 & 0xFF);
            assertEquals(255, voidTexel >> 8 & 0xFF);
            assertTrue((voidTexel & 0xFF) > 80);
            // The land around the area is filled to the bottom of the world and faces no void above y 1.
            int land = texel(map, 720, -5000);
            assertEquals(1, land >> 16 & 0xFF);
            assertEquals(0, land >> 8 & 0xFF);
            assertEquals(0, land & 0xFF);
        }
    }

    @Test
    void terrainMapMarksWhereWaterFallsIntoTheVoid() throws IOException {
        try (InputStream in = SkyIslandsVoid.class.getResourceAsStream(
                "/assets/wynnvista/textures/effects/" + SkyIslandsVoid.MAP)) {
            BufferedImage map = ImageIO.read(in);
            // Sky Falls: one of its columns of water, and open void far from any.
            assertEquals(255, texel(map, 1416, -4578) >>> 24);
            assertEquals(0, texel(map, 1313, -4393) >>> 24);
        }
    }

    @Test
    void airEffectIsDrawnOnlyAroundTheCameraAndItsPlacesAreOnTheMap() {
        SkyIslandsAir air = new SkyIslandsAir();
        String source = EffectProgram.source(air.shader());
        assertTrue(source.contains("const float RANGE = " + (int) SkyIslandsAir.RANGE + ".0;"));
        assertFalse(source.contains("#include"));
        assertFalse(air.halfResolution());
        assertEquals(SkyIslandsVoid.MAP, air.terrainMap());
        double[][] places = {{SkyIslandsAir.WIND_X, SkyIslandsAir.WIND_Z}, {SkyIslandsAir.STARS_X, SkyIslandsAir.STARS_Z},
                {SkyIslandsAir.SPARKLES_X, SkyIslandsAir.SPARKLES_Z}};
        for (double[] place : places) {
            float x = SkyIslandsAir.onMapX(place[0]);
            float z = SkyIslandsAir.onMapZ(place[1]);
            assertTrue(x > 0 && x < SkyIslandsVoid.MAP_SIZE_X && z > 0 && z < SkyIslandsVoid.MAP_SIZE_Z);
        }
        // From a corner of the map the effect is still within its view distance.
        assertTrue(Math.hypot(SkyIslandsVoid.MAP_SIZE_X, SkyIslandsVoid.MAP_SIZE_Z) / 2 < air.maxViewDistance());
        // It is in range from the map's corner and from just outside it or above it, and from no further.
        int east = SkyIslandsVoid.MAP_MIN_X + SkyIslandsVoid.MAP_SIZE_X;
        assertTrue(air.inRange(east, 60, SkyIslandsVoid.MAP_MIN_Z));
        assertTrue(air.inRange(east + 40, 60, -4700));
        assertFalse(air.inRange(east + 65, 60, -4700));
        assertTrue(air.inRange(1300, SkyIslandsAir.TOP_Y + 60, -4700));
        assertFalse(air.inRange(1300, SkyIslandsAir.TOP_Y + 65, -4700));
    }

    @Test
    void voidIsInRangeFromItsBoxAndTheLandBesideItOnly() {
        SkyIslandsVoid effect = new SkyIslandsVoid();
        assertTrue(effect.inRange(1300, 400, -4600), "from any height over it");
        assertTrue(effect.inRange(SkyIslandsVoid.MIN_X - 600, 150, -4600), "from the Canyon of the Lost");
        assertTrue(effect.inRange(1300, 150, SkyIslandsVoid.NORTH_Z - 600), "from Molten Heights");
        assertFalse(effect.inRange(SkyIslandsVoid.MIN_X - 650, 150, -4600));
        assertFalse(effect.inRange(SkyIslandsVoid.MIN_X - 500, 150, SkyIslandsVoid.NORTH_Z - 500), "measured to the corner");
    }

    private static int texel(BufferedImage map, int x, int z) {
        return map.getRGB(x - SkyIslandsVoid.MAP_MIN_X, z - SkyIslandsVoid.MAP_MIN_Z);
    }

    @Test
    void boxHoldsTheFloorUnderTheWorld() {
        WorldEffect.Bounds box = new SkyIslandsVoid().bounds();
        assertEquals(SkyIslandsVoid.ABYSS_Y, box.minY(), "the abyss is the floor of the box");
        assertTrue(SkyIslandsVoid.ABYSS_Y < 0 && box.maxY() <= 1, "below the world's lowest blocks and spikes");
        // The corners of the Sky Islands the effect was asked for.
        assertTrue(box.minX() <= 776 && box.maxX() >= 1468 && box.minZ() <= -4928 && box.maxZ() >= -4427);
        // The void is larger than the terrain map on every side.
        assertTrue(box.minX() < SkyIslandsVoid.MAP_MIN_X && box.minZ() < SkyIslandsVoid.MAP_MIN_Z);
        assertTrue(box.maxX() > SkyIslandsVoid.MAP_MIN_X + SkyIslandsVoid.MAP_SIZE_X);
        assertTrue(box.maxZ() > SkyIslandsVoid.MAP_MIN_Z + SkyIslandsVoid.MAP_SIZE_Z);
        assertEquals(0, SkyIslandsVoid.MAP_MIN_X % 16);
        assertEquals(0, Math.floorMod(SkyIslandsVoid.MAP_MIN_Z, 16));
    }

    @Test
    void floorAndHazeRunOnPastTheBoxOnlyFromInsideIt() {
        SkyIslandsVoid effect = new SkyIslandsVoid();
        assertEquals(1f, SkyIslandsVoid.skirt(1306, -4592), "the middle of the void");
        // Outside the box, and on its sides, nothing changes from the box alone.
        assertEquals(0f, SkyIslandsVoid.skirt(SkyIslandsVoid.MIN_X - 300, -4600));
        assertEquals(0f, SkyIslandsVoid.skirt(SkyIslandsVoid.MAX_X, -4600));
        assertEquals(0f, SkyIslandsVoid.skirt(1300, SkyIslandsVoid.NORTH_Z));
        assertEquals(effect.bounds(), effect.viewBounds(SkyIslandsVoid.MIN_X - 300, 150, -4600));
        // It comes in evenly over the same blocks as the fade at the sides.
        assertEquals(0.5f, SkyIslandsVoid.skirt(SkyIslandsVoid.MIN_X + SkyIslandsVoid.EDGE / 2, -4600), 1e-6);
        assertEquals(1f, SkyIslandsVoid.skirt(1300, SkyIslandsVoid.SOUTH_Z - SkyIslandsVoid.EDGE));
        assertTrue(EffectProgram.source(effect.shader()).contains("const float EDGE = 96.0;"));
        // From inside, the view reaches out to the horizon, at the same heights, and the box itself stays put:
        // the fog table covers the box, and a table thousands of blocks wide would blur the fog of other effects.
        WorldEffect.Bounds view = effect.viewBounds(1306, 40, -4592);
        assertEquals(SkyIslandsVoid.MIN_X - SkyIslandsVoid.SKIRT, view.minX());
        assertEquals(SkyIslandsVoid.SOUTH_Z + SkyIslandsVoid.SKIRT, view.maxZ());
        assertEquals(SkyIslandsVoid.ABYSS_Y, view.minY());
        assertEquals(SkyIslandsVoid.TOP_Y, view.maxY());
        assertEquals(SkyIslandsVoid.MIN_X, effect.bounds().minX());
        // What is left of the view under the horizon is under a pixel to a few, from as high as the islands reach.
        assertTrue(Math.toDegrees(Math.atan((256 - SkyIslandsVoid.ABYSS_Y) / SkyIslandsVoid.SKIRT)) < 0.6);
    }

    @Test
    void shownWithTheMainMapTerrainAroundIt() {
        SkyIslandsVoid effect = new SkyIslandsVoid();
        VisibilitySnapshot main = new VisibilitySnapshot("play.wynncraft.com", OVERWORLD, MaskMode.MAIN,
                RegionPolicy.mask(MaskMode.MAIN), 1);
        VisibilitySnapshot light = new VisibilitySnapshot("play.wynncraft.com", OVERWORLD, MaskMode.LIGHT,
                RegionPolicy.mask(MaskMode.LIGHT), 1);
        assertTrue(EffectRegion.shows(main, true, OVERWORLD, 1050, -4600, effect.anchorX(), effect.anchorZ()));
        assertFalse(EffectRegion.shows(light, true, OVERWORLD, 1050, -4600, effect.anchorX(), effect.anchorZ()));
    }

    @Test
    void patternsStayFixedToTheWorldAndRepeatWithoutAJump() {
        assertEquals(10.5f, SkyIslandsVoid.wrap(10.5), 1e-4);
        assertEquals(SkyIslandsVoid.wrap(-4690.25), SkyIslandsVoid.wrap(-4690.25 + SkyIslandsVoid.NOISE_PERIOD), 1e-3);
        assertTrue(SkyIslandsVoid.wrap(-0.5) >= 0 && SkyIslandsVoid.wrap(-0.5) < SkyIslandsVoid.NOISE_PERIOD);
        assertEquals(SkyIslandsVoid.phase(0, 0.5f), SkyIslandsVoid.phase(SkyIslandsVoid.CYCLE_TICKS, 0.5f), 1e-7);
        assertEquals(SkyIslandsVoid.cloudPhase(0, 0.5f), SkyIslandsVoid.cloudPhase(SkyIslandsVoid.CLOUD_CYCLE_TICKS, 0.5f), 1e-7);
        // The cloud banks are the slower of the two.
        assertTrue(SkyIslandsVoid.cloudPhase(1000, 0) < SkyIslandsVoid.phase(1000, 0));
        for (long time = -40000; time < 40000; time += 777) {
            float phase = SkyIslandsVoid.phase(time, 0);
            assertTrue(phase >= 0 && phase < 1, "time " + time);
        }
    }
}
