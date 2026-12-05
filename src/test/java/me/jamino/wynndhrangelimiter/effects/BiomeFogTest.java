package me.jamino.wynndhrangelimiter.effects;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BiomeFogTest {
    private static final float[] GREY = {0.5f, 0.5f, 0.5f};
    private static final float[] GREEN = {0.2f, 0.8f, 0.2f};
    /** Colours are kept as the image holds them, in steps of 1/255. */
    private static final double STEP = 0.5 / 255 + 1e-6;

    @Test
    void fogGrowsFromItsStartToItsEndAndStaysThere() {
        BiomeFog fog = BiomeFog.of(10, 50, 0, 100, 1, GREY, GREY, 0, 4096);
        assertEquals(0, fog.at(5), 1e-6);
        assertEquals(0.5, fog.at(30), 1e-6);
        assertEquals(1, fog.at(50), 1e-6);
        assertEquals(1, fog.at(2000), 1e-6);
    }

    @Test
    void strengthIsTheDensitySettingEasedTimesTheFadeIn() {
        BiomeFog fog = BiomeFog.of(10, 50, 0, 50, 0.5f, GREY, GREY, 0, 4096);
        assertEquals((1 - Math.pow(0.5, 1.5)) * 0.5, fog.at(2000), 1e-6);
    }

    @Test
    void noFogWhileFadedOutOrAtNoDensity() {
        assertNull(BiomeFog.of(10, 50, 0, 100, 0, GREY, GREY, 0, 4096));
        assertNull(BiomeFog.of(10, 50, 0, 0, 1, GREY, GREY, 0, 4096));
    }

    @Test
    void minimumDistanceMovesTheFogOutKeepingItsDepth() {
        BiomeFog fog = BiomeFog.of(10, 50, 120, 100, 1, GREY, GREY, 0, 4096);
        assertEquals(80, fog.start(), 1e-6);
        assertEquals(0.5, fog.at(100), 1e-6);
        // A minimum nearer than the biome's own end changes nothing.
        assertEquals(10, BiomeFog.of(10, 50, 40, 100, 1, GREY, GREY, 0, 4096).start(), 1e-6);
    }

    @Test
    void fogWithoutDepthIsFullFromItsStart() {
        BiomeFog fog = BiomeFog.of(30, 30, 0, 100, 1, GREY, GREY, 0, 4096);
        assertEquals(0, fog.at(29), 1e-6);
        assertEquals(1, fog.at(31), 1e-6);
    }

    @Test
    void fogIsFullPastTheVanillaWorldHoweverLongItIs() {
        BiomeFog fog = BiomeFog.of(0, 1024, 0, 100, 1, GREY, GREY, 0, 96);
        assertEquals(60 / 1024.0, fog.at(60), 1e-6);
        assertEquals(1, fog.at(96), 1e-6);
        assertEquals(1, fog.at(600), 1e-6);
    }

    @Test
    void hidesOnlyWhatIsWhollyInFullFog() {
        BiomeFog full = BiomeFog.of(0, 1024, 0, 100, 1, GREY, GREY, 0, 96);
        assertTrue(full.hides(600));
        assertFalse(full.hides(60));
        assertFalse(full.hides(-20));
        // A fog that is not at full strength hides nothing.
        assertFalse(BiomeFog.of(0, 1024, 0, 80, 1, GREY, GREY, 0, 96).hides(600));
        assertFalse(BiomeFog.of(0, 1024, 0, 100, 0.9f, GREY, GREY, 0, 96).hides(600));
    }

    @Test
    void colourIsMixedTowardsTheUntintedOne() {
        BiomeFog fog = BiomeFog.of(10, 50, 0, 100, 1, GREY, GREEN, 0.5f, 4096);
        assertEquals(0.35, fog.red(), STEP);
        assertEquals(0.65, fog.green(), STEP);
        assertEquals(0.5, BiomeFog.of(10, 50, 0, 100, 1, GREY, GREEN, 0, 4096).green(), STEP);
    }

    @Test
    void darkFogIsLiftedToAMinimumBrightnessKeepingItsHue() {
        float[] dark = {0.02f, 0.04f, 0.02f};
        BiomeFog fog = BiomeFog.of(10, 50, 0, 100, 1, dark, dark, 0, 4096);
        assertEquals(0.12, 0.2126 * fog.red() + 0.7152 * fog.green() + 0.0722 * fog.blue(), STEP);
        assertEquals(2, fog.green() / fog.red(), 0.05);
        float[] black = {0, 0, 0};
        assertEquals(0.10, BiomeFog.of(10, 50, 0, 100, 1, black, black, 0, 4096).green(), STEP);
    }

    @Test
    void colourIsOneTheImageCanHold() {
        BiomeFog fog = BiomeFog.of(10, 50, 0, 100, 1, new float[] {0.69f, 0.80f, 1.0f}, GREY, 0, 4096);
        assertEquals(176 / 255.0, fog.red(), 1e-6);
        assertEquals(204 / 255.0, fog.green(), 1e-6);
        assertEquals(1, fog.blue(), 1e-6);
    }
}
