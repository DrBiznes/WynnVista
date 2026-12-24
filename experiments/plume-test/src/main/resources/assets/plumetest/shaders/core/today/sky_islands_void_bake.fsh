#version 330
#extension GL_ARB_separate_shader_objects : require

// Made by tools/convert_today.py from sky_islands_void_bake.fsh; do not edit.

#include <plumetest:effect_scene.glsl>
#include <plumetest:noise.glsl>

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


// The pixel art of the Sky Islands void, drawn once a frame: TEXELS by TEXELS texels for each of its LAYERS,
// stacked, the deepest at the bottom, and above them one more for the islands. A texel is one pixel of the art,
// premultiplied colour and opacity. Every pattern here tiles over a layer's repeat, so the effect can wrap its
// lookups without a seam. The gas, the veil and the banks swirl and mix slowly over time, like paint. Two things
// keep that smooth: their noise is blended from one slice of time to the next here, at full precision, not by the
// texture filter's 256 steps; and a pixel that the edge of a flat band passes over fades from the one shade to
// the next over a short stretch of the noise instead of flicking. The few bright stars, the galaxy and the
// islands keep their shapes.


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
const float ISLE_CELL = 4.0;            // side of one pixel of an island, in blocks
// Blocks below where the void begins that a level's tops lie, and how far its deepest spike hangs below them.
// All lie well below the cloud banks, which drift over them: the first two between the far banks and the veil,
// the last between the veil and the deep sky; none reaches a layer.
const float ISLE_TOP[ISLES] = float[](300.0, 420.0, 620.0);
const float ISLE_HEIGHT[ISLES] = float[](75.0, 100.0, 160.0);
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


layout(location = 0) out vec4 fragColor;

// The deep sky, after the palette of a pixel-art nebula: a dark indigo field, purple towards one side, the gas in
// bands from slate blue to near white.
const vec3 FIELD[4] = vec3[](vec3(0.094, 0.067, 0.235), vec3(0.137, 0.094, 0.318), vec3(0.200, 0.122, 0.400),
        vec3(0.290, 0.141, 0.470));
const vec3 GAS[5] = vec3[](vec3(0.231, 0.212, 0.494), vec3(0.310, 0.294, 0.612), vec3(0.420, 0.404, 0.757),
        vec3(0.569, 0.553, 0.878), vec3(0.800, 0.784, 0.988));
const vec3 STAR_WHITE = vec3(0.96, 0.95, 1.0);
const vec3 STAR_TEAL = vec3(0.62, 0.90, 0.84);
// The banks: purple far below, pink nearer, each darkest in its body and lightest along the edge the light is on.
const vec3 FAR_BANK[4] = vec3[](vec3(0.235, 0.110, 0.380), vec3(0.329, 0.157, 0.490), vec3(0.420, 0.208, 0.596),
        vec3(0.533, 0.290, 0.706));
const vec3 NEAR_BANK[5] = vec3[](vec3(0.392, 0.157, 0.478), vec3(0.545, 0.220, 0.588), vec3(0.706, 0.329, 0.718),
        vec3(0.851, 0.490, 0.851), vec3(0.957, 0.675, 0.945));
const vec3 NEAR_LILAC[5] = vec3[](vec3(0.329, 0.173, 0.510), vec3(0.459, 0.255, 0.651), vec3(0.596, 0.396, 0.808),
        vec3(0.745, 0.592, 0.933), vec3(0.878, 0.788, 0.996));

// The few things of their own in the deep sky, placed by hand under the widest gaps between the islands (from the
// terrain map, sky_islands.png): where each lies along the ground
// (x and z, in blocks; the deep sky does not drift, so straight below a camera there is what is seen), what it is
// (0 a bright star, 1 a spiral galaxy), and its look, as brightStar() and galaxy() read it.
const int WONDERS = 3;
const vec2 WONDER_AT[WONDERS] = vec2[](vec2(1422.0, -4674.0), vec2(959.0, -4621.0), vec2(793.0, -4690.0));
const int WONDER_KIND[WONDERS] = int[](1, 0, 0);
const vec3 WONDER_LOOK[WONDERS] = vec3[](vec3(0.0, 0.15, 0.8), vec3(0.8, 0.2, 0.2), vec3(0.3, 0.9, 0.8));
const float WONDER_REACH = 40.0;        // pixels from its middle past which nothing of one is drawn
const int ISLE_GRID = 64;               // pixels per side of a square that may hold one island
const float ISLE_SHARE[ISLES] = float[](0.12, 0.15, 0.18);  // share of them that do, per layer of islands
const float DEBRIS = 0.012;             // share of 3-pixel squares around an island that hold a loose rock
const float ISLE_REACH = 2.05;          // radii of an island past which nothing of it lies: rocks to 1.6 plus the crag's 0.45
const float SOFT = 0.3;                 // share of a band, at its end, over which a pixel fades to the next shade
// Whole repeats of the noise in time per cycle of the phase, so its wrap is not seen. At 1 the largest swirls of
// the gas took about 50 seconds to change and the sky looked still; at these the gas rolls like a lava lamp, its
// biggest blobs reshaping over some 8 seconds and its fine threads over one or two.
const float GAS_FLOW = 6.0;             // the gas, and the warp that bends it
const float VEIL_FLOW = 4.0;            // the veil's wisps, which also drift as a whole (layerDrift)
const float FIELD_FLOW = 3.0;           // the dark field under the gas, slower and larger
const float FIELD_WARP = 0.07;          // share of a layer the field's warps carry it, each of the two
const float FIELD_SOFT = 0.14;          // share of a field shade, at its end, over which a pixel fades to the next

/**
 * Smooth noise over a layer, which tiles: p is the place in its repeat, 0..1, `scale` whole repeats of the noise.
 * One repeat of the noise has NOISE_SIZE cells, so at scale 1 a cell is a sixteenth of a layer's TEXELS.
 */
float layerNoise(vec2 p, float scale, float seed) {
    return noise(vec3(p * scale, seed));
}

float layerFbm(vec2 p, float scale, float seed, int octaves) {
    return fbm(vec3(p * scale, seed), octaves);
}

/**
 * noise() with its blend from one slice of z to the next done here: the texture filter blends in 256 steps,
 * which is not seen across space but jerks a pattern that changes over time. Two lookups.
 */
float flowNoise(vec3 p) {
    p *= NOISE_SIZE;
    vec2 f = fract(p.xy);
    vec2 uv = (mod(floor(p.xy), NOISE_SIZE) + f * f * (3.0 - 2.0 * f) + 0.5) / NOISE_SIZE;
    float slice = floor(p.z);
    float w = p.z - slice;
    float a = noiseSlice(uv * NOISE_SIZE + 1.0, mod(slice + 0.0, NOISE_SIZE));
    float b = noiseSlice(uv * NOISE_SIZE + 1.0, mod(slice + 1.0, NOISE_SIZE));
    return mix(a, b, w * w * (3.0 - 2.0 * w));
}

/**
 * layerFbm for a pattern that changes with time: `time` moves through z, one whole repeat of the noise per
 * cycle of a phase, so the wrap of the phase is not seen.
 */
float flowFbm(vec2 p, float scale, float time, int octaves) {
    vec3 q = vec3(p * scale, time);
    float sum = 0.0;
    float weight = 0.5;
    float total = 0.0;
    for (int i = 0; i < octaves; i++) {
        sum += weight * flowNoise(q);
        total += weight;
        weight *= 0.5;
        q = q * 2.0 + vec3(0.37, 0.11, 0.73);
    }
    return sum / total;
}

/**
 * v in `steps` flat bands between from and to, as a level from 0 to steps - 1 that is whole inside a band and
 * rises to the next over the last SOFT of it. Across space that is a narrow seam; over time, as the pattern
 * moves, a pixel the edge passes over fades to the next shade.
 */
float softLevel(float v, float from, float to, float steps) {
    float x = clamp((v - from) / (to - from), 0.0, 0.9999) * steps;
    float band = floor(x);
    return min(band + smoothstep(1.0 - SOFT, 1.0, x - band), steps - 1.0);
}

/**
 * softLevel with its own share of the band to fade over: narrower than SOFT gives the crisper edge of globs that
 * do not mix.
 */
float edgeLevel(float v, float from, float to, float steps, float soft) {
    float x = clamp((v - from) / (to - from), 0.0, 0.9999) * steps;
    float band = floor(x);
    return min(band + smoothstep(1.0 - soft, 1.0, x - band), steps - 1.0);
}

/**
 * The dark field: four shades from indigo to purple in globs, like oil and water that will not mix, stirred
 * slowly. Its noise is warped twice by noise that flows itself, so the globs are drawn out, folded round each
 * other and pinched apart instead of only swelling in place; each glob keeps a crisp edge.
 */
vec3 fieldAt(vec2 p) {
    float time = FIELD_FLOW * uPhase;
    vec2 one = vec2(flowFbm(p, 1.0, 0.13 + time, 3), flowFbm(p + 0.41, 1.0, 0.52 + time, 3)) - 0.5;
    vec2 q = p + FIELD_WARP * one;
    vec2 two = vec2(flowFbm(q + 0.17, 1.0, 0.77 + time, 3), flowFbm(q + 0.63, 1.0, 0.35 + time, 3)) - 0.5;
    float field = flowFbm(q + FIELD_WARP * two, 1.0, 0.91 + time, 3);
    float level = edgeLevel(field, 0.36, 0.64, 4.0, FIELD_SOFT);
    int low = int(level);
    return mix(FIELD[low], FIELD[min(low + 1, 3)], level - float(low));
}

/** The gas's shade at a level of softLevel(), 0 for none: the field shows there. */
vec3 gasShade(int level, vec3 field) {
    return level == 0 ? field : GAS[level - 1];
}

/** v in `steps` flat bands between from and to: 0 below from, 1 above to. */
float bands(float v, float from, float to, float steps) {
    return floor(clamp((v - from) / (to - from), 0.0, 0.999) * steps) / (steps - 1.0);
}

/**
 * A bright star at offset d from its middle, in pixels: a white or teal pixel with a cross of fading arms and,
 * for some, a faint ring. Colour and how much of it covers the pixel.
 */
vec4 brightStar(vec2 d, vec3 look) {
    float arm = 4.0 + floor(look.x * 4.0);
    vec2 a = abs(d);
    float glow = 0.0;
    if (a.x + a.y < 0.5) glow = 1.0;
    else if (min(a.x, a.y) < 0.5 && max(a.x, a.y) <= arm) glow = 0.95 - 0.65 * max(a.x, a.y) / arm;
    else if (a.x < 1.5 && a.y < 1.5) glow = 0.55;
    else if (a.x + a.y < 2.5 && min(a.x, a.y) < 1.5) glow = 0.25;
    if (look.y < 0.4 && abs(length(d) - (arm + 2.5)) < 0.5) glow = max(glow, 0.3);
    return vec4(look.z < 0.65 ? STAR_WHITE : STAR_TEAL, glow);
}

/** A spiral galaxy at offset d: a tilted disc with two arms, in a few shades of lilac. */
vec4 galaxy(vec2 d, vec3 look) {
    float turn = look.y * 6.2832;
    vec2 r = mat2(cos(turn), sin(turn), -sin(turn), cos(turn)) * d;
    r.y /= 0.42;
    float radius = length(r) / (14.0 + 10.0 * look.z);
    if (radius >= 1.0) return vec4(0.0);
    float arms = 0.5 + 0.5 * cos(2.0 * atan(r.y, r.x) - 9.0 * radius);
    float light = (1.0 - radius) * (0.35 + 0.65 * arms) + 0.6 * smoothstep(0.25, 0.0, radius);
    float level = bands(light, 0.25, 0.95, 5.0);
    return level > 0.0 ? vec4(mix(vec3(0.62, 0.45, 0.88), vec3(0.97, 0.93, 1.0), level), 0.35 + 0.65 * level) : vec4(0.0);
}

/** The deep sky at one of its pixels. */
vec3 deepSky(ivec2 texel, vec2 p) {
    vec3 colour = fieldAt(p);

    if (uGas > 0.5) {
        // The gas: a swirl of noise bent by noise, only where a slower noise lets it be, in five bands.
        // The warp flows too, so the blobs are carried round each other instead of only changing shape in place.
        float time = GAS_FLOW * uPhase;
        vec2 bend = vec2(flowFbm(p, 1.0, 0.27 + time, 3), flowFbm(p + 0.37, 1.0, 0.61 + time, 3)) - 0.5;
        vec2 bent = p + 0.03 * bend;
        float swirl = flowFbm(bent, 1.0, 0.43 + time, 4);
        float where = smoothstep(0.50, 0.64, layerFbm(p, 1.0, 0.83, 2));
        float gas = swirl * where;
        float level = softLevel(gas, 0.36, 0.66, 6.0);
        int low = int(level);
        vec3 ground = colour;
        colour = mix(gasShade(low, ground), gasShade(min(low + 1, 5), ground), level - float(low));
        // Bright threads wind through the thick of it, along the ridges of a finer swirl, and fade in and out.
        float ridge = 1.0 - abs(2.0 * flowFbm(bent + 0.11, 2.0, 0.29 + time, 3) - 1.0);
        float thick = smoothstep(1.7, 2.3, level);
        colour = mix(colour, GAS[3], smoothstep(0.92, 0.935, ridge) * thick);
        colour = mix(colour, GAS[4], smoothstep(0.96, 0.975, ridge) * thick);
    }

    // Here and there under the void, one thing of its own: a bright star or a spiral galaxy.
    for (int i = 0; i < WONDERS && uStars > 0.5; i++) {
        vec2 at = mod(WONDER_AT[i], PERIOD) / LAYER_CELL[0];
        vec2 d = mod(vec2(texel) - floor(at) + float(TEXELS / 2), float(TEXELS)) - float(TEXELS / 2);
        if (max(abs(d.x), abs(d.y)) > WONDER_REACH) continue;
        vec3 look = WONDER_LOOK[i];
        vec4 wonder = WONDER_KIND[i] == 0 ? brightStar(d, look) : galaxy(d, look);
        colour = mix(colour, wonder.rgb, wonder.a);
    }

    return colour;
}

/** The veil: pale wisps of gas along the ridges of a noise, seen through. */
vec4 veil(vec2 p) {
    vec2 bend = vec2(layerFbm(p, 1.0, 0.19, 3), layerFbm(p + 0.53, 1.0, 0.47, 3)) - 0.5;
    float ridge = 1.0 - abs(2.0 * flowFbm(p + 0.03 * bend, 1.0, 0.91 + VEIL_FLOW * uPhase, 3) - 1.0);
    float where = smoothstep(0.45, 0.65, layerFbm(p, 1.0, 0.37, 3));
    float level = softLevel(ridge * where, 0.62, 0.92, 4.0) / 3.0;
    vec3 colour = mix(vec3(0.459, 0.443, 0.800), vec3(0.729, 0.706, 0.957), level);
    float alpha = min(level * 3.0, 1.0) * (0.22 + 0.33 * level);
    return vec4(colour * alpha, alpha);
}

/**
 * A layer of cloud banks: a height field of noise, cloud where it is above `cover`, its body in flat bands that
 * get lighter towards the light and along the edges that face it.
 */
vec4 banks(vec2 p, float scale, float seed, float cover, bool near) {
    float churn = seed + 2.0 * uCloudPhase;
    vec2 bend = vec2(layerFbm(p, 1.0, seed + 0.21, 3), layerFbm(p + 0.29, 1.0, seed + 0.67, 3)) - 0.5;
    vec2 q = p + 0.02 * bend;
    float height = flowFbm(q, scale, churn, 3);
    // The edge of a bank fades in over a short rise of the noise, so a bank grows over a pixel without a flick.
    float edge = smoothstep(cover - 0.008, cover, height);
    if (edge <= 0.0) return vec4(0.0);
    // Lit from one side of the sky: the side of a bank turned to it is lighter, and its edge there lightest.
    float nudge = 3.0 / float(TEXELS);
    float towards = flowFbm(q + vec2(-0.6, 0.8) * nudge, scale, churn, 3);
    float lit = clamp((towards - height) * 25.0, -1.0, 1.0);
    float body = clamp((height - cover) / 0.16, 0.0, 1.0);
    float level = clamp(0.25 + 0.55 * body + 0.45 * lit, 0.0, 1.0);
    // A rim of the lightest shade along the edge turned to the light, a darker one along the edge turned away.
    float rim = 1.0 - smoothstep(0.07, 0.11, body);
    level = mix(level, 1.0, rim * smoothstep(0.1, 0.2, lit));
    level = mix(level, 0.0, rim * smoothstep(-0.1, -0.2, lit));
    vec3 colour;
    if (near) {
        float shade = softLevel(level, 0.0, 1.0, 5.0);
        int i = int(shade);
        int j = min(i + 1, 4);
        float lilac = layerNoise(p, 1.0, seed + 0.53);
        colour = lilac > 0.58 ? mix(NEAR_LILAC[i], NEAR_LILAC[j], shade - float(i))
                : mix(NEAR_BANK[i], NEAR_BANK[j], shade - float(i));
    } else {
        float shade = softLevel(level, 0.0, 1.0, 4.0);
        int i = int(shade);
        colour = mix(FAR_BANK[i], FAR_BANK[min(i + 1, 3)], shade - float(i));
    }
    return vec4(colour * edge, edge);
}

/**
 * A level of islands at a pixel, packed as isleAt() in sky_islands_void.fsh unpacks it: how thick it is, 0 off
 * any island and rising to 15 in its middle, times 16, plus how many pairs of pixels away the nearest island or
 * rock is at least, up to 15. Each square of ISLE_GRID may hold an island, an oval of its own size and turn with a
 * craggy rim; the thickest of those around wins. Loose rocks lie in a ring around each island. Nothing of an
 * island reaches past ISLE_REACH times its radius, so the nearest one is no nearer than that bound.
 */
float isles(ivec2 texel, vec2 p, int isle) {
    float seed = 23.0 + 7.0 * float(isle);
    int squares = TEXELS / ISLE_GRID;
    ivec2 square = texel / ISLE_GRID;
    float crag = layerFbm(p, 4.0, 0.17 + 0.23 * float(isle), 3) - 0.5;
    float best = -1.0e3;
    float clear = 30.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            ivec2 other = square + ivec2(x, y);
            ivec2 wrapped = (other + squares) % squares;
            vec3 r = hash3(vec3(vec2(wrapped), seed));
            if (r.x >= ISLE_SHARE[isle]) continue;
            vec3 shape = hash3(vec3(vec2(wrapped), seed + 0.5));
            vec2 centre = vec2(other * ISLE_GRID) + mix(vec2(float(ISLE_GRID) * 0.3), vec2(float(ISLE_GRID) * 0.7), r.yz);
            float radius = mix(9.0, 24.0, shape.x * shape.x);
            float turn = shape.y * 6.2832;
            vec2 from = vec2(texel) + 0.5 - centre;
            // Stretching the oval only moves its rim inwards, so the bound needs no turn or stretch.
            clear = min(clear, length(from) - ISLE_REACH * radius - 2.0);
            vec2 offset = mat2(cos(turn), sin(turn), -sin(turn), cos(turn)) * from;
            offset.y *= mix(1.0, 1.9, shape.z);
            best = max(best, 1.0 - length(offset) / radius + 0.9 * crag);
        }
    }
    float thick = best > 0.0 ? max(1.0, floor(best * 15.0 + 0.5)) : 0.0;
    // A rock: within the ring around an island where 1 - distance / radius + crag is above -0.6, which is inside
    // ISLE_REACH radii however the crag falls.
    if (best <= 0.0 && best > -0.6 && hash3(vec3(vec2(texel / 3), seed + 0.9)).x < DEBRIS) thick = 5.0;
    return (min(thick, 15.0) * 16.0 + clamp(floor(max(clear, 0.0) / 2.0), 0.0, 15.0)) / 255.0;
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    int band = pixel.y / TEXELS;
    ivec2 texel = ivec2(pixel.x, pixel.y - band * TEXELS);
    // Only the layers in use are in the bake, one to a band.
    int layer = -1;
    for (int i = 0; i <= ISLE_LAYER; i++) {
        if (bakeRow(i) == band) layer = i;
    }
    vec2 p = (vec2(texel) + 0.5) / float(TEXELS);
    if (layer == 0) fragColor = vec4(deepSky(texel, p), 1.0);
    else if (layer == 1) fragColor = veil(p);
    else if (layer == 2) fragColor = banks(p, 1.0, 0.15, 0.60, false);
    else if (layer == 3) fragColor = banks(p, 1.0, 0.55, 0.61, true);
    else if (layer == ISLE_LAYER) fragColor = vec4(isles(texel, p, 0), isles(texel, p, 1), isles(texel, p, 2), 1.0);
    else fragColor = vec4(0.0);
}
