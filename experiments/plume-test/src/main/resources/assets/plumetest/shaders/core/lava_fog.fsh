#version 330
#extension GL_ARB_separate_shader_objects : require

// The lava fog by formula: what the layer's height profile adds up to along a stretch of the ray is worked out
// exactly, so a few long stretches do where a march needs many short ones. The billows and wisps come from a
// texture made once, read at two heights and blended, so they also change with height.

#include <plumetest:effect_scene.glsl>
#include <plumetest:effect_depth.glsl>

layout(std140) uniform Effect {
    vec3 uOrigin;        // as in nether_fog_shape.glsl
    vec2 uExtent;
    vec2 uCore;
    float uThickness;
    vec3 uPortal;
    float uDrift;
    vec3 uLightColor;
    vec3 uAmbient;
    float uEmission;
};

uniform sampler2D uDetail;       // one repeat of the noise: r: billows, g: wisps, b: its coarsest part, a: shafts

layout(location = 0) out vec4 fragColor;

const float NOISE_PERIOD = 640.0;
const float EXTINCTION = 0.03;
const float HAZE = 0.35;
const float BILLOWS = 1.3;
const float WISPS = 9.0;
const float RISE = 10.0;
const float LEVEL = 26.0;               // blocks of height over which one reading of the texture changes into the next
const int STRETCHES = 20;
const float MAX_DEPTH = 380.0;
const float NEAR_CLEAR = 0.3;
const float NEAR_RANGE = 48.0;
const float MAX_OPACITY = 0.93;

/** What (1 - y / top)^2 adds up to from the floor to height y. */
float below(float y, float top) {
    float left = 1.0 - clamp(y / top, 0.0, 1.0);
    return top * (1.0 - left * left * left) / 3.0;
}

vec4 detailAt(vec2 at, float height, float lod) {
    float level = height / LEVEL;
    float k = floor(level);
    vec2 a = vec2(0.37, 0.71) * k;
    vec4 low = textureLod(uDetail, at + a, lod);
    vec4 high = textureLod(uDetail, at + a + vec2(0.37, 0.71), lod);
    float f = level - k;
    return mix(low, high, f * f * (3.0 - 2.0 * f));
}

vec3 fogGlow(vec3 q) {
    vec3 glow = mix(vec3(0.85, 0.24, 0.06), vec3(0.45, 0.05, 0.03), smoothstep(0.0, 0.9, q.y / uThickness));
    float portal = 1.0 - min(length(vec3(q.x - uPortal.x, q.y * 0.6, q.z - uPortal.y)) / uPortal.z, 1.0);
    return mix(glow, vec3(0.60, 0.16, 0.95), portal * portal * (3.0 - 2.0 * portal));
}

void main() {
    vec2 uv = gl_FragCoord.xy / uViewSize;
    vec2 ndc = uv * 2.0 - 1.0;
    vec3 dir;
    fragColor = vec4(0.0);
    float limit = beginRay(uv, ndc, dir);
    vec2 span = boxSpan(dir);
    vec3 from = -uOrigin;

    // Only the part of the ray inside the ellipse the fog ends at.
    vec2 o = from.xz / uExtent;
    vec2 d = dir.xz / uExtent;
    float a = dot(d, d);
    float b = dot(o, d);
    float c = dot(o, o) - 1.0;
    float root = b * b - a * c;
    if (root <= 0.0) return;
    root = sqrt(root);
    span.x = max(span.x, (-b - root) / a);
    span.y = min(min(span.y, (-b + root) / a), limit);
    if (span.y <= span.x) return;
    span.y = min(span.y, span.x + MAX_DEPTH);

    vec3 scattered = vec3(0.48, 0.19, 0.16) * lightOn(skyLight(uAmbient, uLightColor, dir.y), 0.5, 0.3, vec3(0.0));
    vec3 colour = vec3(0.0);
    float transmittance = 1.0;
    vec2 odd = mod(floor(gl_FragCoord.xy), 2.0);
    float offset = 0.2 + 0.2 * (odd.x == odd.y ? odd.x * 2.0 : 1.0 + odd.x * 2.0);
    float length_ = span.y - span.x;
    float begin = span.x;
    for (int i = 0; i < STRETCHES; i++) {
        // Short stretches at the near end, long ones far away.
        float share = (float(i) + 1.0) / float(STRETCHES);
        float end = span.x + length_ * share * mix(share, 1.0, 0.35);
        float dt = end - begin;
        float t = begin + dt * offset;
        vec3 q = from + dir * t;
        float y0 = from.y + dir.y * begin;
        float y1 = from.y + dir.y * end;
        // As coarse a level as the stretch is long across the ground, and no finer than the pixel.
        float lod = log2(max(max(0.075 * dt * length(dir.xz), 0.004 * t), 1.0));
        vec4 detail = detailAt(vec2(q.x + 0.3 * q.y, q.z) / NOISE_PERIOD + uDrift, q.y + 0.35 * q.x + 260.0 * uDrift, lod);

        float outer = length(q.xz / uExtent);
        float core = length(q.xz / uCore);
        float away = core <= 1.0 ? 0.0 : (core - 1.0) / max(core - outer, 1.0e-3);
        float edge = 1.0 - smoothstep(0.0, 1.0, away + (detail.b - 0.5) * 0.7 * min(away * 4.0, 1.0));
        float top = uThickness * mix(0.4, 1.0, edge);
        float mean = abs(y1 - y0) > 0.5 ? (below(y1, top) - below(y0, top)) / (y1 - y0)
                : pow(clamp(1.0 - 0.5 * (y0 + y1) / top, 0.0, 1.0), 2.0);
        float rise = smoothstep(0.0, RISE, q.y - detail.b * 14.0);
        float thick = HAZE + BILLOWS * smoothstep(0.3, 0.7, detail.r) + WISPS * detail.g;
        float density = edge * edge * edge * rise * mean * thick;
        density *= mix(NEAR_CLEAR, 1.0, smoothstep(4.0, NEAR_RANGE, t));
        vec3 glow = fogGlow(q) * (0.6 + 1.3 * detail.a);
        vec3 lit = glow * uEmission * (0.7 + 0.5 * smoothstep(0.5, 3.0, density)) + scattered;
        float alpha = 1.0 - exp(-density * EXTINCTION * dt);
        colour += transmittance * alpha * lit;
        transmittance *= 1.0 - alpha;
        begin = end;
        if (transmittance < 0.03) break;
    }
    float alpha = 1.0 - transmittance;
    if (alpha < 0.004) return;
    float keep = min(1.0, MAX_OPACITY / alpha);
    float haze = 1.0 - exp(-span.x * 0.00022);
    fragColor = underClouds(vec4(colour, alpha) * keep, vec4(0.0), haze, vec4(0.0), vec3(0.0));
}
