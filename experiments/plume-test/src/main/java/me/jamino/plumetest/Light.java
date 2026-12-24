package me.jamino.plumetest;

/** The light of mid-morning (time 3000) in clear weather by WynnVista's own rules, so that every run is lit alike. */
final class Light {
    private static final float LENGTH = (float) Math.sqrt(0.5 + 0.5 + 0.0625);
    static final float X = 0.7071f / LENGTH;
    static final float Y = 0.7071f / LENGTH;
    static final float Z = 0.25f / LENGTH;
    static final float RED = 0.92f;
    static final float GREEN = 0.90f;
    static final float BLUE = 0.86f;
    static final float SKY_RED = 0.5704f;
    static final float SKY_GREEN = 0.6014f;
    static final float SKY_BLUE = 0.682f;
    static final float GLOW = 0.1f;

    private Light() {}
}
