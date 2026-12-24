#version 330
#extension GL_ARB_separate_shader_objects : require

// Made by tools/convert_today.py from sky_islands_void_clouds_bake.fsh; do not edit.

#include <plumetest:effect_scene.glsl>
#include <plumetest:noise.glsl>

layout(std140) uniform Effect {
    vec3 uLevels;
    vec2 uAreaMin;
    vec2 uAreaMax;
    float uSkirt;
    vec2 uNoiseOrigin;
    float uCloudPhase;
    vec3 uLightDir;
    vec3 uLightColor;
    vec3 uAmbient;
    float uGlow;
};


// The cloud cover of every column of the square clouds' two lattices, drawn once a frame into a texel per
// column: the first lattice in rg, the second in ba. r and b: how far the column's noise is past COVER, as
// clumpCover() gives it; g and a: clumpLevel(), which says the height its clump floats at. A view ray
// then reads one texel per column it walks through instead of five noise lookups, and gets the same numbers.


// Shared by the square clouds over the Sky Islands void and the bake of their cover
// (sky_islands_void_clouds_bake.fsh): where the clumps are, their light and their colours. Include after
// scene.glsl. The clouds are their own pass, drawn over the void (sky_islands_void.fsh), which has its own
// noise, repeat and layers.


const float PERIOD = 2048.0;            // blocks per repeat of the noise; SkyIslandsVoidClouds.NOISE_PERIOD

const float CELL = 4.0;                 // blocks between the two levels a clump can float at
const int LAYERS = 4;                   // CELLs above the top of the lowest that cloud can reach
const float COVER = 0.60;               // noise above which a place holds cloud; higher is fewer and smaller clumps
const float CHURN = 8.0;                // noise repeats the clumps change through per cycle of uCloudPhase; a whole number
const float GATHER = 4.0;               // and the groups of clumps; a whole number
const float CELLS_NEAR = 220.0;         // blocks from the camera at which the clumps start to fade out
const float CELLS_FAR = 520.0;          // and where they are gone
const float EDGE = 96.0;                // blocks from the sides of the box over which everything fades out

const vec3 VIOLET = vec3(0.46, 0.17, 0.95);
// The cloud, after the launch clouds: white, some of it faintly rose or blue, and a blush along its foot.
const vec3 CLOUD_WHITE = vec3(0.97, 0.97, 0.99);
const vec3 CLOUD_ROSE = vec3(0.98, 0.91, 0.95);
const vec3 CLOUD_BLUE = vec3(0.89, 0.94, 1.0);
const vec3 CLOUD_BLUSH = vec3(0.96, 0.80, 0.90);
const vec3 NIGHT_LIGHT = vec3(0.11, 0.10, 0.17);    // light of its own the cloud keeps at night, times uGlow

vec3 skylight = vec3(0.0);      // the sky light the cloud is lit by, set by cloudLight()
// Under a pack with a light card (lightOn() in scene.glsl): how much of the pack's sun or moon light and of
// its sky light a full share of the cloud's is, and the share of that light's hue the cloud takes on. The void
// is dark: with 1 and 1 its cloud was as bright as snow in the sun, and brighter at night than before.
// Most of it is the sky's light: the pack's moon on white is a neutral grey, which is tan against its blue night.
const vec3 CARD = vec3(0.2, 0.8, 0.5);
const float CARD_NIGHT = 0.5;   // share of NIGHT_LIGHT kept under a light card, where the pack's moon lights the cloud too

vec3 hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}

/**
 * noise() at xy and z, with the blend between the two slices of z done here. The texture filter blends in 256
 * steps from one texel to the next, which is not seen across space but jerks whatever follows one value over
 * time, such as the size of a cuboid. Two lookups.
 */
float noiseOver(vec2 xy, float z) {
    vec2 q = xy * NOISE_SIZE;
    vec2 f = fract(q);
    vec2 uv = (mod(floor(q), NOISE_SIZE) + f * f * (3.0 - 2.0 * f) + 0.5) / NOISE_SIZE;
    z *= NOISE_SIZE;
    float slice = floor(z);
    float a = noiseSlice(uv * NOISE_SIZE + 1.0, mod(slice + 0.0, NOISE_SIZE));
    float b = noiseSlice(uv * NOISE_SIZE + 1.0, mod(slice + 1.0, NOISE_SIZE));
    return mix(a, b, z - slice);
}

/**
 * How much cloud stands at p, a place in noise repeats: cloud where it is above COVER, and taller the further
 * past. It has peaks about 16 blocks apart, each a clump, and a slow part that gathers the clumps into groups.
 * Both change with time, the clumps faster than the groups, so the cloud swells, thins and forms anew.
 */
float clumpCover(vec2 p) {
    return 0.62 * noiseOver(p * 4.0, 0.37 + CHURN * uCloudPhase) + 0.38 * noiseOver(p, 0.71 + GATHER * uCloudPhase);
}

/** Above 0.5 where the clump at p begins one layer higher, so that clumps float at two heights. */
float clumpLevel(vec2 p) {
    return noise(vec3(p * 2.0, 0.13));
}

/** The light of its own the cloud keeps at night; less under a light card, which has the pack's moon in it. */
vec3 nightLight() {
    return NIGHT_LIGHT * uGlow * (cardLit ? CARD_NIGHT : 1.0);
}

/**
 * The light on cloud that gets `sky` of its even share of the sky's light and `sun` of its even share of the
 * sun's or moon's; cloudLight() first.
 */
vec3 cloudLit(float sky, float sun) {
    return lightOn(skylight, 0.9 * sky, 0.35 * sun, CARD);
}

/**
 * The light the cloud is lit by: the sky at the horizon, for the cloud lies below the camera, and the sun or
 * moon by day; little at night.
 */
vec3 cloudLight() {
    skylight = skyLight(uAmbient, uLightColor, 0.0);
    return cloudLit(1.0, 1.0);
}

/** 1 further inside the void's own box than EDGE, falling to 0 at its sides, for a place on the ground. */
float withinArea(vec2 at) {
    vec2 inside = min(at - uAreaMin, uAreaMax - at);
    return smoothstep(0.0, EDGE, min(inside.x, inside.y));
}

/** How much of the cloud t blocks along the ray is there: it stays over the void's own box, skirt or not. */
float cloudWithin(vec3 dir, float t) {
    return max(withinArea(dir.xz * t), 1.0 - uSkirt);
}

/** Blocks along the ray from inside the void's own box to where it leaves through a side. */
float areaExit(vec3 dir) {
    vec2 inv = 1.0 / mix(dir.xz, vec2(1.0e-7), lessThan(abs(dir.xz), vec2(1.0e-7)));
    vec2 far = max(uAreaMin * inv, uAreaMax * inv);
    return min(far.x, far.y);
}

/** How far along the ray cloud can be, given that it ends at `to` anyway: the skirt holds none. */
float cloudEnd(vec3 dir, float to) {
    return uSkirt >= 1.0 ? min(to, areaExit(dir)) : to;
}

/**
 * The finished pixel: `whole` is the premultiplied colour and opacity of the cloud the ray met, the first of it
 * `first` blocks along the ray. Aerial perspective, a shader pack's fog and any of its clouds between the camera
 * and these are put on it, and towards the sides of the void's box they fade out.
 */
vec4 finished(vec4 whole, float first, vec2 uv, vec2 ndc, vec3 dir) {
    vec4 cloud;
    float cloudAt = cloudDistance(uv, ndc, dir, cloud);
    float distant = 1.0 - exp(-first * 0.00022);
    vec4 result = underClouds(whole, cloudAt < first ? vec4(0.0) : whole, distant, cloud, dir * first);
    return result * max(withinArea(dir.xz * first), uSkirt);
}


// The two lattices of columns the square clouds' cuboids sit in, shared by sky_islands_void_clouds.fsh and the
// bake of their cover (sky_islands_void_clouds_bake.fsh). Include after sky_islands_void_clouds_shape.glsl.

const float PUFF = 8.0;                 // side of one column of a lattice, which holds at most one cuboid
const vec3 PUFF_SHIFT = vec3(4.5, 2.5, 4.5);    // the second lattice against the first; no two faces share a plane
const float COLUMNS = PERIOD / PUFF;    // columns of a lattice per repeat of the noise, each way: SkyIslandsVoidClouds.COLUMNS

/** Where column `column` (0 to COLUMNS each way) of lattice `set` reads the cloud's noise, in noise repeats. */
vec2 columnPlace(vec2 column, int set) {
    return ((column + 0.5) * PUFF + (set == 0 ? vec2(0.0) : PUFF_SHIFT.xz)) / PERIOD;
}


layout(location = 0) out vec4 fragColor;

void main() {
    vec2 column = floor(gl_FragCoord.xy);
    vec2 one = columnPlace(column, 0);
    vec2 two = columnPlace(column, 1);
    fragColor = vec4(clumpCover(one) - COVER, clumpLevel(one), clumpCover(two) - COVER, clumpLevel(two));
}
