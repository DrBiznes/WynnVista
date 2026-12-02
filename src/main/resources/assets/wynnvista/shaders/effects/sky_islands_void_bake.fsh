#version 330 core

// The pixel art of the Sky Islands void, drawn once a frame: TEXELS by TEXELS texels for each of its LAYERS,
// stacked, the deepest at the bottom, and above them one more for the islands. A texel is one pixel of the art,
// premultiplied colour and opacity. Every pattern here tiles over a layer's repeat, so the effect can wrap its
// lookups without a seam. The gas, the veil and the banks swirl and mix slowly over time, like paint. Two things
// keep that smooth: their noise is blended from one slice of time to the next here, at full precision, not by the
// texture filter's 256 steps; and a pixel that the edge of a flat band passes over fades from the one shade to
// the next over a short stretch of the noise instead of flicking. The field, the stars, the galaxies and the
// islands keep their shapes.

#include "scene.glsl"

#include "sky_islands_void_shape.glsl"

layout(location = 0) out vec4 fragColor;

// The deep sky, after the palette of a pixel-art nebula: a dark indigo field, purple towards one side, the gas in
// bands from slate blue to near white.
const vec3 FIELD[4] = vec3[](vec3(0.094, 0.067, 0.235), vec3(0.137, 0.094, 0.318), vec3(0.200, 0.122, 0.400),
        vec3(0.290, 0.141, 0.470));
const vec3 GAS[5] = vec3[](vec3(0.231, 0.212, 0.494), vec3(0.310, 0.294, 0.612), vec3(0.420, 0.404, 0.757),
        vec3(0.569, 0.553, 0.878), vec3(0.800, 0.784, 0.988));
const vec3 STAR_WHITE = vec3(0.96, 0.95, 1.0);
const vec3 STAR_TEAL = vec3(0.62, 0.90, 0.84);
const vec3 STAR_PINK = vec3(0.98, 0.78, 0.96);
// The banks: purple far below, pink nearer, each darkest in its body and lightest along the edge the light is on.
const vec3 FAR_BANK[4] = vec3[](vec3(0.235, 0.110, 0.380), vec3(0.329, 0.157, 0.490), vec3(0.420, 0.208, 0.596),
        vec3(0.533, 0.290, 0.706));
const vec3 NEAR_BANK[5] = vec3[](vec3(0.392, 0.157, 0.478), vec3(0.545, 0.220, 0.588), vec3(0.706, 0.329, 0.718),
        vec3(0.851, 0.490, 0.851), vec3(0.957, 0.675, 0.945));
const vec3 NEAR_LILAC[5] = vec3[](vec3(0.329, 0.173, 0.510), vec3(0.459, 0.255, 0.651), vec3(0.596, 0.396, 0.808),
        vec3(0.745, 0.592, 0.933), vec3(0.878, 0.788, 0.996));

const float STARS = 0.012;              // share of the deep sky's pixels that hold a star
const int FLARE_GRID = 24;              // pixels per side of a square that may hold one flaring star
const float FLARES = 0.10;              // share of them that do
const int GALAXY_GRID = 96;             // and the same for a spiral galaxy
const float GALAXIES = 0.18;
const int METEOR_GRID = 128;            // and for the path of a shooting star
const float METEORS = 0.35;             // share of those paths in use
const float METEOR_TIME = 0.0025;       // share of a cycle of the phase a shooting star takes: about 4 seconds
const int ISLE_GRID = 64;               // pixels per side of a square that may hold one island
const float ISLE_SHARE[ISLES] = float[](0.30, 0.38, 0.45);  // share of them that do, per layer of islands
const float DEBRIS = 0.0035;            // share of 3-pixel squares near no island that hold a loose rock
const float SOFT = 0.3;                 // share of a band, at its end, over which a pixel fades to the next shade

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
    vec2 uv = (floor(p.xy) + f * f * (3.0 - 2.0 * f) + 0.5) / NOISE_SIZE;
    float slice = floor(p.z);
    float w = p.z - slice;
    float a = textureLod(uNoise, vec3(uv, (slice + 0.5) / NOISE_SIZE), 0.0).r;
    float b = textureLod(uNoise, vec3(uv, (slice + 1.5) / NOISE_SIZE), 0.0).r;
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

/** The gas's shade at a level of softLevel(), 0 for none: the field shows there. */
vec3 gasShade(int level, vec3 field) {
    return level == 0 ? field : GAS[level - 1];
}

/** v in `steps` flat bands between from and to: 0 below from, 1 above to. */
float bands(float v, float from, float to, float steps) {
    return floor(clamp((v - from) / (to - from), 0.0, 0.999) * steps) / (steps - 1.0);
}

/** Offset of this pixel from the nearest pixel picked in the squares of `grid` around it, and that square's hash. */
vec2 nearestPicked(ivec2 texel, int grid, float share, float seed, out vec3 random) {
    ivec2 square = texel / grid;
    vec2 best = vec2(1.0e4);
    random = vec3(0.0);
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            ivec2 other = square + ivec2(x, y);
            ivec2 wrapped = (other + TEXELS / grid) % (TEXELS / grid);
            vec3 r = hash3(vec3(vec2(wrapped), seed));
            if (r.x >= share) continue;
            // Kept off the square's edges so that a shape reaching out of it is not cut by the third square over.
            vec2 at = vec2(other * grid) + floor(mix(vec2(float(grid) * 0.25), vec2(float(grid) * 0.75), r.yz));
            vec2 offset = vec2(texel) - at;
            if (dot(offset, offset) < dot(best, best)) {
                best = offset;
                random = r;
            }
        }
    }
    return best;
}

/** The deep sky at one of its pixels. */
vec3 deepSky(ivec2 texel, vec2 p) {
    // The field: dark, in four flat shades that drift slowly from indigo to purple across the sky.
    float field = layerFbm(p, 1.0, 0.13, 3) * 0.75 + layerNoise(p, 1.0, 0.71) * 0.25;
    vec3 colour = FIELD[int(bands(field, 0.30, 0.70, 4.0) * 3.0 + 0.5)];

    // The gas: a swirl of noise bent by noise, only where a slower noise lets it be, in five bands.
    vec2 bend = vec2(layerFbm(p, 1.0, 0.27, 3), layerFbm(p + 0.37, 1.0, 0.61, 3)) - 0.5;
    vec2 bent = p + 0.03 * bend;
    float swirl = flowFbm(bent, 1.0, 0.43 + uPhase, 4);
    float where = smoothstep(0.50, 0.64, layerFbm(p, 1.0, 0.83, 2));
    float gas = swirl * where;
    float level = softLevel(gas, 0.36, 0.66, 6.0);
    int low = int(level);
    vec3 ground = colour;
    colour = mix(gasShade(low, ground), gasShade(min(low + 1, 5), ground), level - float(low));
    // Bright threads wind through the thick of it, along the ridges of a finer swirl, and fade in and out.
    float ridge = 1.0 - abs(2.0 * flowFbm(bent + 0.11, 2.0, 0.29 + uPhase, 3) - 1.0);
    float thick = smoothstep(1.7, 2.3, level);
    colour = mix(colour, GAS[3], smoothstep(0.92, 0.935, ridge) * thick);
    colour = mix(colour, GAS[4], smoothstep(0.96, 0.975, ridge) * thick);

    // Stars: single pixels, more of them in the gas, in three colours, a few twinkling.
    vec3 random = hash3(vec3(vec2(texel), 3.0));
    if (random.x < STARS * (0.6 + 1.4 * where)) {
        vec3 tint = random.y < 0.70 ? STAR_WHITE : random.y < 0.85 ? STAR_TEAL : STAR_PINK;
        float twinkle = random.z < 0.08 ? 0.8 + 0.2 * sin(6.2832 * (uPhase * 200.0 + random.z * 9.0)) : 1.0;
        colour = mix(colour, tint, (0.55 + 0.45 * fract(random.z * 7.0)) * twinkle);
    }

    // Flaring stars: a bright pixel with a cross of fading arms; now and then a ring around it as well.
    vec3 flareRandom;
    vec2 d = nearestPicked(texel, FLARE_GRID, FLARES, 7.0, flareRandom);
    if (d.x < 1.0e3) {
        float arm = 2.0 + floor(flareRandom.y * 4.0);
        vec2 a = abs(d);
        float glow = 0.0;
        if (a.x + a.y < 0.5) glow = 1.0;
        else if (min(a.x, a.y) < 0.5 && max(a.x, a.y) <= arm) glow = 0.9 - 0.6 * max(a.x, a.y) / arm;
        else if (a.x < 1.5 && a.y < 1.5) glow = 0.45;
        if (flareRandom.z < 0.25) {
            float ring = abs(length(d) - (arm + 2.0));
            if (ring < 0.5) glow = max(glow, 0.3);
        }
        vec3 tint = flareRandom.z < 0.6 ? STAR_WHITE : STAR_TEAL;
        colour = mix(colour, tint, glow);
    }

    // Spiral galaxies: a tilted disc with two arms, in a few shades of lilac.
    vec3 galaxyRandom;
    d = nearestPicked(texel, GALAXY_GRID, GALAXIES, 11.0, galaxyRandom);
    if (d.x < 1.0e3) {
        float turn = galaxyRandom.y * 6.2832;
        vec2 r = mat2(cos(turn), sin(turn), -sin(turn), cos(turn)) * d;
        r.y /= 0.42;
        float size = 9.0 + 8.0 * galaxyRandom.z;
        float radius = length(r) / size;
        if (radius < 1.0) {
            float arms = 0.5 + 0.5 * cos(2.0 * atan(r.y, r.x) - 9.0 * radius);
            float light = (1.0 - radius) * (0.35 + 0.65 * arms) + 0.6 * smoothstep(0.25, 0.0, radius);
            float level = bands(light, 0.25, 0.95, 5.0);
            if (level > 0.0) colour = mix(colour, mix(vec3(0.62, 0.45, 0.88), vec3(0.97, 0.93, 1.0), level), 0.35 + 0.65 * level);
        }
    }

    // A shooting star: a short trail that fades behind its head, now and then along one of a few paths.
    vec3 meteorRandom;
    ivec2 square = texel / METEOR_GRID;
    meteorRandom = hash3(vec3(vec2(square), 19.0));
    if (meteorRandom.x < METEORS) {
        float cycle = fract(uPhase * 40.0 + meteorRandom.y);
        if (cycle < METEOR_TIME) {
            float progress = cycle / METEOR_TIME;
            vec2 start = vec2(square * METEOR_GRID) + vec2(0.2, 0.7) * float(METEOR_GRID);
            vec2 heading = normalize(vec2(1.0, -0.55 - 0.6 * meteorRandom.z));
            vec2 head = start + heading * progress * float(METEOR_GRID) * 0.7;
            vec2 rel = vec2(texel) - floor(head);
            float along = -dot(rel, heading);
            float across = abs(dot(rel, vec2(-heading.y, heading.x)));
            if (across < 0.75 && along > -0.5 && along < 14.0) {
                float trail = along < 0.5 ? 1.0 : 0.8 * (1.0 - along / 14.0);
                colour = mix(colour, STAR_WHITE, trail * smoothstep(1.0, 0.85, progress));
            }
        }
    }
    return colour;
}

/** The veil: pale wisps of gas along the ridges of a noise, seen through. */
vec4 veil(vec2 p) {
    vec2 bend = vec2(layerFbm(p, 1.0, 0.19, 3), layerFbm(p + 0.53, 1.0, 0.47, 3)) - 0.5;
    float ridge = 1.0 - abs(2.0 * flowFbm(p + 0.03 * bend, 1.0, 0.91 + uPhase, 3) - 1.0);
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
 * How thick a layer of islands is at a pixel: 0 off any island, rising to 1 in its middle, as isleThickness()
 * reads it. Each square of ISLE_GRID may hold an island, an oval of its own size and turn with a craggy rim; the
 * thickest of those around wins. Loose rocks lie in the open between them.
 */
float isles(ivec2 texel, vec2 p, int isle) {
    float seed = 23.0 + 7.0 * float(isle);
    int squares = TEXELS / ISLE_GRID;
    ivec2 square = texel / ISLE_GRID;
    float crag = layerFbm(p, 4.0, 0.17 + 0.23 * float(isle), 3) - 0.5;
    float best = 0.0;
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
            vec2 offset = mat2(cos(turn), sin(turn), -sin(turn), cos(turn)) * (vec2(texel) + 0.5 - centre);
            offset.y *= mix(1.0, 1.9, shape.z);
            best = max(best, 1.0 - length(offset) / radius + 0.9 * crag);
        }
    }
    if (best <= 0.0) {
        ivec2 rock = texel / 3;
        if (hash3(vec3(vec2(rock), seed + 0.9)).x < DEBRIS) return 0.3;
    }
    return clamp(best, 0.0, 1.0);
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    int layer = pixel.y / TEXELS;
    ivec2 texel = ivec2(pixel.x, pixel.y - layer * TEXELS);
    vec2 p = (vec2(texel) + 0.5) / float(TEXELS);
    if (layer == 0) fragColor = vec4(deepSky(texel, p), 1.0);
    else if (layer == 1) fragColor = veil(p);
    else if (layer == 2) fragColor = banks(p, 1.0, 0.15, 0.60, false);
    else if (layer == 3) fragColor = banks(p, 1.0, 0.55, 0.61, true);
    else fragColor = vec4(isles(texel, p, 0), isles(texel, p, 1), isles(texel, p, 2), 1.0);
}
