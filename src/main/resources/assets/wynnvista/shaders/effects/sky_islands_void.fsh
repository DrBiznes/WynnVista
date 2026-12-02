#version 330 core

// The void under the Sky Islands: a pixel-art night sky seen from above, painted by sky_islands_void_bake.fsh
// in layers that lie at their own depths under the floor of the box. A pixel looks up one texel of each layer
// where its ray would cross that layer's plane, and lays them over each other, the deepest first.

#include "scene.glsl"

#include "sky_islands_void_shape.glsl"

uniform sampler2D uBake;        // the layers' pixel art, from sky_islands_void_bake.fsh

layout(location = 0) out vec4 fragColor;       // premultiplied colour and opacity
layout(location = 1) out float fragDistance;   // terrain distance, for the half-resolution path

const float MURK = 0.0011;              // per block of a layer's depth and of slant past straight down, the dark it dims into
const vec3 MURK_COLOUR = vec3(0.075, 0.052, 0.170);
const float SHARP = 1.6;                // screen pixels per pixel of the art at which a layer is drawn whole
const float BLUR = 0.6;                 // and at which it is lost in the murk, so it does not shimmer
const float DAY = 0.8;                  // its brightness by day, against the night
const float HORIZON_BLEND = 0.05;       // sine of the angle below the horizon over which the floor takes the sky's colour there

/**
 * One layer where the ray crosses it: premultiplied colour and opacity. It dims into the murk the further the
 * view slants and the deeper the layer, and where its pixels grow too small to see it is the murk alone.
 */
vec4 layerAt(int layer, vec3 dir, float pixelAngle) {
    float t = (uLevels.x - LAYER_DEPTH[layer]) / dir.y;
    float cell = LAYER_CELL[layer];
    float repeat = float(TEXELS) * cell;
    vec2 at = mod(uNoiseOrigin + dir.xz * t - layerDrift(layer), repeat);
    ivec2 texel = clamp(ivec2(floor(at / cell)), ivec2(0), ivec2(TEXELS - 1));
    vec4 art = texelFetch(uBake, texel + ivec2(0, layer * TEXELS), 0);
    float slant = 1.0 / -dir.y - 1.0;
    float footprint = cell * -dir.y / (t * pixelAngle);
    float murk = 1.0 - exp(-MURK * LAYER_DEPTH[layer] * slant) * smoothstep(BLUR, SHARP, footprint);
    return vec4(mix(art.rgb, MURK_COLOUR * art.a, murk), art.a);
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

    float pixelAngle = length(viewRay(ndc + vec2(0.0, 2.0 / uViewSize.y)) - dir);
    vec3 colour = layerAt(0, dir, pixelAngle).rgb;
    for (int layer = 1; layer < LAYERS; layer++) {
        vec4 over = layerAt(layer, dir, pixelAngle);
        colour = over.rgb + colour * (1.0 - over.a);
    }
    colour *= mix(DAY, 1.0, uGlow);

    // From inside the box the floor runs on to the horizon, and there goes into the sky with no line between them.
    vec3 sky = uSkyMatch > 0.5 ? skyAt(0.0, false).rgb : vec3(-1.0);
    vec3 horizon = sky.r < 0.0 ? uFogColor : sky;
    colour = mix(colour, horizon, uSkirt * (1.0 - smoothstep(0.0, HORIZON_BLEND, -dir.y)));
    fragColor = finished(vec4(colour, 1.0), floorAt, uv, ndc, dir);
}

#include "effect_main.glsl"
