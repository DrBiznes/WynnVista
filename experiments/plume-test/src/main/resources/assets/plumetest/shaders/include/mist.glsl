// The mist by a map from above: how high its surface stands over every 2 by 2 blocks and how dense it is there are
// worked out once a frame, and so is the sun's light on it. The view then only reads the two maps.
// The shape and the numbers are those of today's mistwoods_mist.fsh, where they are explained.

layout(std140) uniform Effect {
    vec4 uMap;
    float uCameraY;
    vec2 uNoiseOrigin;
    float uPhase;
    vec3 uLightDir;
    vec3 uLightColor;
    vec3 uAmbient;
    float uGlow;
    float uInBiomeFog;
};

const float TOP = 165.0;
const float FLOOR = 28.0;
const float RISE = 24.0;
const float SWELL = 8.0;
const float BILLOW = 15.0;
const float PUFF = 5.0;
const float WISP = 3.5;
const float SOFT = 10.0;
const float FUZZ = 10.0;
const float CALM_SHARE = 0.25;
const float SPILL_BILLOW = 0.3;
const float SPILL_DENSE = 3.0;
const float FALL_DENSE = 7.0;
const float LIP_DENSE = 4.0;
const float LIP_DEEP = 7.0;
const float FALL_FAR = 96.0;
const float LIP = 7.0;
const float PLUNGE = 2.0;
const float FALL_SKIN = 3.0;
const float FALL_OUT = 2.0;
const float FALL_FAST = 9.0;
const float FALL_SLOW = 4.4;
const float FALL_EASE = 8.0;
const float STRAND = 4.0;
const float STRAND_VEIL = 0.55;
const float STRAND_CUT = 1.6;
const float FALL_BULGE = 5.5;
const float FALL_RAGGED = 22.0;
const float FALL_CALM = 0.6;
const float FALL_LEAN = 0.5;
const float SPRAY_FROM = 5.0;
const float SPRAY_FULL = 36.0;
const float SPRAY_SKIN = 1.6;
const float SPRAY_THIN = 0.8;
const float SPRAY_OUT = 0.2;
const float SPRAY_EDGE = 0.07;
const float POOL_FLAT = 0.85;
const float FOOT = 4.0;
const float SPLASH = 0.2;
const float SPLASH_MOST = 40.0;
const float SPLASH_REACH = 10.0;
const float EXTINCTION = 0.075;
const float SHADE = 0.032;
const float AMBIENT_DEPTH = 20.0;
const float NEAR_CLEAR = 0.1;
const float NEAR_RANGE = 80.0;
const float FAR = 1300.0;
const float MAX_OPACITY = 0.98;
const float SKIRT = 56.0;
const float PERIOD = 2048.0;
const vec2 WIND = vec2(-3.0, 1.0);
const float CHURN = 12.0;
const float RUN = 100.0;
const float TEXEL = 2.0;                // blocks to a texel of the two maps
const float LIT_DEEP = 14.0;            // blocks below the surface the light map's second value is for, a third of the way to its third

float densityAt(float under) {
    float s = smoothstep(-FUZZ, SOFT, under);
    return s * s;
}
