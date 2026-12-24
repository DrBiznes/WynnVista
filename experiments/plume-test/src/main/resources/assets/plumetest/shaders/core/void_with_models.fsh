#version 330
#extension GL_ARB_separate_shader_objects : require

// Today's sky_islands_void.fsh with the islands taken from an image of their models (isles.fsh), not walked through.

#include <plumetest:effect_scene.glsl>
#include <plumetest:effect_depth.glsl>

layout(std140) uniform Effect {
    vec3 uLevels;
    vec2 uAreaMin;
    vec2 uAreaMax;
    float uSkirt;
    vec2 uNoiseOrigin;
    float uPhase;
    float uCloudPhase;
    float uGlow;
    vec4 uRows;
    float uGas;
    float uStars;
};


// The void under the Sky Islands: a pixel-art night sky seen from above, painted by sky_islands_void_bake.fsh
// in layers that lie at their own depths under the floor of the box, with levels of islands between them. A pixel
// looks up each layer where its ray would cross that layer's plane, walks down through each level of islands,
// and lays them over each other, the deepest first.


// Shared by the Sky Islands void and its bake (sky_islands_void_bake.fsh): the layers of the pixel-art sky under
// the islands, where each lies, its pixels and its colours. Include after scene.glsl.
//
// The void is a painted night sky seen from above: far below the floor of the box a deep layer of dark violet
// with a nebula of banded gas and, far apart, a bright star or a spiral galaxy; above
// it a veil of pale gas; above that two layers of cloud banks, purple and then pink, drawn in flat bands like
// pixel art. Each layer is a plane at its own depth, so they slide against each other as the camera moves.
// Between the layers float three levels of islands, dark against the sky: a flat top and, under it, rock that
// narrows in steps to the spikes under its thickest parts, like the islands of the Void below Ahmsord. The bake
// draws every layer once a frame, a texel per pixel of the art, and how thick each level of islands is in one
// more; the effect reads the layers' texels and walks down through the islands.

// The parts of the void switched on in the config (SkyIslandsVoid.parts()). A layer that is off is not in the bake:
// the layers in use are stacked with no gap, and uRows says which band of the bake holds each.

const float PERIOD = 8192.0;            // blocks per repeat of the deep layers; SkyIslandsVoid.NOISE_PERIOD
const int LAYERS = 4;                   // deep sky, veil, far banks, near banks; SkyIslandsVoid.LAYERS
const int TEXELS = 1024;                 // pixels of the art per repeat of a layer, each way; SkyIslandsVoid.TEXELS
// Blocks below where the void begins that each layer lies, and the side of one of its pixels. A layer repeats
// every TEXELS of them, which divides PERIOD, so the camera's place in PERIOD places it too.
const float LAYER_DEPTH[LAYERS] = float[](900.0, 560.0, 260.0, 120.0);
const float LAYER_CELL[LAYERS] = float[](8.0, 8.0, 4.0, 4.0);
const int ISLES = 3;                    // levels of islands, the nearest first
const int ISLE_LAYER = LAYERS;          // the bake's layer that holds their thickness, one level per channel
// Blocks below where the void begins that a level's tops lie, and how far its deepest spike hangs below them.
// All lie well below the cloud banks, which drift over them: the first two between the far banks and the veil,
// the last between the veil and the deep sky; none reaches a layer.
const float EDGE = 96.0;                // blocks from the sides of the box over which everything fades out

/** 0..1 hash of a 3D point. */
vec3 hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}

/**
 * The band of the bake that holds a layer, ISLE_LAYER for the islands; -1 for one whose part is switched off.
 * The deep sky is always there, at the bottom.
 */
int bakeRow(int layer) {
    return layer == 0 ? 0 : int(uRows[layer - 1]);
}

/** How far a layer has drifted, in blocks: the banks with the wind, the rest hardly at all. */
vec2 layerDrift(int layer) {
    float repeat = float(TEXELS) * LAYER_CELL[layer];
    // Whole repeats per cycle of the phase, so its wrap from 1 to 0 is not seen.
    if (layer == 1) return vec2(1.0, 1.0) * uPhase * repeat;
    if (layer == 2) return vec2(1.0, 0.0) * uCloudPhase * repeat;
    if (layer == 3) return vec2(2.0, 1.0) * uCloudPhase * repeat;
    return vec2(0.0);
}


uniform sampler2D uIsles;       // the islands on the screen, from isles.fsh
uniform sampler2D uBake;        // the layers' pixel art, from sky_islands_void_bake.fsh

layout(location = 0) out vec4 fragColor;       // premultiplied colour and opacity
float fragDistance;   // terrain distance, for the half-resolution path

const float MURK = 0.0011;              // per block of a layer's depth and of slant past straight down, the dark it dims into
const vec3 MURK_COLOUR = vec3(0.075, 0.052, 0.170);
const float SHARP = 0.9;                // screen pixels per pixel of the art at which a layer is drawn whole
const float BLUR = 0.35;                // and at which it is lost in the murk, so it does not shimmer
const float DAY = 0.8;                  // its brightness by day, against the night
const float HORIZON_BLEND = 0.05;       // sine of the angle below the horizon over which the floor takes the sky's colour there
// The islands, dark against the sky: a near-black top with a rim lit by the sky behind, and rock under it that
// takes more of the sky's violet the deeper it hangs, in bands a step apart.

/** Blocks along a ray to the plane `depth` blocks below where the void begins; huge for a ray that never meets it. */
float planeDistance(vec3 dir, float depth) {
    return (uLevels.x - depth) / min(dir.y, -1.0e-5);
}

/**
 * The art of one layer at `coord`, in its texels within its repeat. Where a texel of the art covers several
 * screen pixels it is drawn flat, with only the pixel on its edge blended with the next texel, so the art is
 * sharp but its edges do not crawl as the camera moves; where it covers about one pixel it is blended evenly.
 * `perPixel` is texels per screen pixel, each way.
 */
vec4 artAt(int layer, vec2 coord, vec2 perPixel) {
    vec2 x = coord - 0.5;
    vec2 cell = floor(x);
    vec2 f = clamp((x - cell - 0.5) / max(perPixel, vec2(1.0e-4)) + 0.5, 0.0, 1.0);
    ivec2 low = ivec2(mod(cell, float(TEXELS)));
    ivec2 high = (low + 1) % TEXELS;
    int row = bakeRow(layer) * TEXELS;
    vec4 a = texelFetch(uBake, ivec2(low.x, low.y + row), 0);
    vec4 b = texelFetch(uBake, ivec2(high.x, low.y + row), 0);
    vec4 c = texelFetch(uBake, ivec2(low.x, high.y + row), 0);
    vec4 d = texelFetch(uBake, ivec2(high.x, high.y + row), 0);
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

/**
 * One layer where the ray crosses it: premultiplied colour and opacity. `dirX` and `dirY` are the rays of the
 * next pixels across and up, which say how large the art's texels are on the screen. The layer dims into the
 * murk the further the view slants and the deeper it lies, and where its texels grow too small to see it is the
 * murk alone.
 */
vec4 layerAt(int layer, vec3 dir, vec3 dirX, vec3 dirY) {
    float depth = LAYER_DEPTH[layer];
    float cell = LAYER_CELL[layer];
    float t = planeDistance(dir, depth);
    vec2 at = dir.xz * t;
    vec2 perPixel = max(abs(dirX.xz * planeDistance(dirX, depth) - at), abs(dirY.xz * planeDistance(dirY, depth) - at)) / cell;
    vec2 coord = mod(uNoiseOrigin + at - layerDrift(layer), float(TEXELS) * cell) / cell;
    vec4 art = artAt(layer, coord, perPixel);
    float slant = 1.0 / -dir.y - 1.0;
    float footprint = 1.0 / max(perPixel.x, perPixel.y);
    float murk = 1.0 - exp(-MURK * depth * slant) * smoothstep(BLUR, SHARP, footprint);
    return vec4(mix(art.rgb, MURK_COLOUR * art.a, murk), art.a);
}

/** What the pixel's islands hide of the layers behind level `isle` and those above it. */
vec4 isleAt(int isle) {
    vec4 there = texelFetch(uIsles, ivec2(gl_FragCoord.xy), 0);
    return int(there.a + 0.5) == isle + 1 ? vec4(there.rgb, 1.0) : vec4(0.0);
}

/** `front` laid over `colour`, both premultiplied, `colour` opaque. */
vec3 over(vec3 colour, vec4 front) {
    return front.rgb + colour * (1.0 - front.a);
}

/**
 * Where the ray ends: at the first terrain, or where it leaves the box at `exit`. From well inside the box a
 * ray that meets no terrain runs on to the floor however far that is, or the last pixels under the horizon,
 * which pass over the skirt's far end, would show the sky's lower half as a line.
 */
float rayEnd(vec3 dir, float exit, float terrain) {
    return uSkirt >= 1.0 && dir.y < 0.0 && terrain >= exit ? uLevels.x / dir.y : min(exit, terrain);
}

/** 1 further inside the void's own box than EDGE, falling to 0 at its sides, for a place on the ground. */
float withinArea(vec2 at) {
    vec2 inside = min(at - uAreaMin, uAreaMax - at);
    return smoothstep(0.0, EDGE, min(inside.x, inside.y));
}

/** Blocks along the ray from inside the void's own box to where it leaves through a side. */
float areaExit(vec3 dir) {
    vec2 inv = 1.0 / mix(dir.xz, vec2(1.0e-7), lessThan(abs(dir.xz), vec2(1.0e-7)));
    vec2 far = max(uAreaMin * inv, uAreaMax * inv);
    return min(far.x, far.y);
}

/**
 * The finished pixel: `whole` is the premultiplied colour and opacity of the floor, `first` blocks along the
 * ray. Aerial perspective, a shader pack's fog and any cloud between the camera and the void are put on it.
 * Seen from outside, the effect fades out towards the sides of its box, so it has no edge where no land hides
 * one. Seen from inside, the floor runs on past them to the horizon and takes the fog of the side of the box it
 * is seen past, as a pack's or LOD mod's fog would otherwise fade it into the sky at the LOD border.
 */
vec4 finished(vec4 whole, float first, vec2 uv, vec2 ndc, vec3 dir) {
    vec4 cloud;
    float cloudAt = cloudDistance(uv, ndc, dir, cloud);
    float fogged = mix(first, min(first, areaExit(dir)), uSkirt);
    float distant = 1.0 - exp(-fogged * 0.00022);
    vec4 result = underClouds(whole, cloudAt < first ? vec4(0.0) : whole, distant, cloud, dir * fogged);
    return result * max(withinArea(dir.xz * first), uSkirt);
}

/** One pixel; main() is in effect_main.glsl. */
void effect() {
    vec2 uv = gl_FragCoord.xy / uViewSize;
    vec2 ndc = uv * 2.0 - 1.0;
    vec3 dir = viewRay(ndc);

    // Pixels without the effect write zero rather than discarding: the half-resolution path needs their distance.
    fragColor = vec4(0.0);
    fragDistance = sceneDistance(uv, ndc);
    if (dir.y > -1.0e-4) return;
    vec2 span = boxSpan(dir);
    float end = rayEnd(dir, span.y, fragDistance);
    float floorAt = uLevels.x / dir.y;
    // The void is seen where the ray reaches the floor of the box before meeting terrain.
    if (end <= span.x || floorAt <= 0.0 || floorAt > end * 1.0001 + 0.01) return;

    vec3 dirX = viewRay(ndc + vec2(2.0 / uViewSize.x, 0.0));
    vec3 dirY = viewRay(ndc + vec2(0.0, 2.0 / uViewSize.y));
    // The deepest first, each level of islands between the two layers of the sky it lies between. A part that is
    // switched off is not in the bake and is not read.
    bool isles = true;
    vec3 colour = layerAt(0, dir, dirX, dirY).rgb;
    if (isles) colour = over(colour, isleAt(2));
    if (bakeRow(1) >= 0) colour = over(colour, layerAt(1, dir, dirX, dirY));
    if (isles) {
        colour = over(colour, isleAt(1));
        colour = over(colour, isleAt(0));
    }
    if (bakeRow(2) >= 0) {
        colour = over(colour, layerAt(2, dir, dirX, dirY));
        colour = over(colour, layerAt(3, dir, dirX, dirY));
    }
    colour *= mix(DAY, 1.0, uGlow);

    // From inside the box the floor runs on to the horizon, and there goes into the sky with no line between them.
    vec3 sky = false ? vec3(-1.0) : vec3(-1.0);
    vec3 horizon = sky.r < 0.0 ? uFogColor : sky;
    colour = mix(colour, horizon, uSkirt * (1.0 - smoothstep(0.0, HORIZON_BLEND, -dir.y)));
    fragColor = finished(vec4(colour, 1.0), floorAt, uv, ndc, dir);
}


void main() {
    effect();
    if (fragColor.a < 0.002) fragColor = vec4(0.0);
}
