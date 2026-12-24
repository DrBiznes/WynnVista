#version 330
#extension GL_ARB_separate_shader_objects : require

#include <plumetest:effect_scene.glsl>
#include <plumetest:effect_depth.glsl>
#include <plumetest:mist.glsl>

uniform sampler2D uSurface;      // from mist_surface.fsh
uniform sampler2D uLight;        // from mist_light.fsh
uniform sampler2D uDetail;       // fine noise, made once

layout(location = 0) out vec4 fragColor;

const vec3 MIST = vec3(0.89, 0.94, 0.90);
const float FOG_FLOOR = 0.12;
const vec3 NIGHT_LIGHT = vec3(0.045, 0.06, 0.05);
const float SKY_TINT = 0.5;
const float SUN_SHARE_MIST = 1.0;
const float FORWARD_MOST = 1.5;
const float SKY_DEEP = 0.4;
const float SKY_TOP = 0.8;
const float SKY_ABOVE = 0.3;
const float KNEE = 0.65;
const float WHITE = 0.95;
const int STEPS = 56;
const float FRAY_LEVEL = 7.0;           // blocks of height over which one part of it changes into the next
const float FRAY_PERIOD = 128.0;        // blocks to a repeat of the fine noise

float meanDensity(vec3 a, vec3 b) {
    float low = min(a.z, b.z);
    float high = max(a.z, b.z);
    float share = 0.5 * (a.x + b.x);
    if (high - low < 0.01) return share * densityAt(0.5 * (low + high));
    // Clear above the haze, full below the soft edge, and Simpson's rule over what lies between.
    float from = clamp(low, -FUZZ, SOFT);
    float to = clamp(high, -FUZZ, SOFT);
    float between = (to - from) * (densityAt(from) + 4.0 * densityAt(0.5 * (from + to)) + densityAt(to)) / 6.0;
    return share * (between + max(high - max(low, SOFT), 0.0)) / (high - low);
}

float phase(float towards, float g) {
    float k = 1.0 + g * g - 2.0 * g * towards;
    return (1.0 - g * g) / (k * sqrt(k));
}

vec3 rollOff(vec3 lit) {
    float l = luminance(lit);
    if (l <= KNEE) return lit;
    float range = WHITE - KNEE;
    return lit * (KNEE + range * (1.0 - exp(-(l - KNEE) / range))) / l;
}

float deep = 0.0;        // set by mist(): blocks of height below the surface
float fine = 0.5;        // and the fine noise there

/** The flat noise at a place, changing from one part of it to another with height. */
float fineAt(vec2 at, float y, float lod) {
    float level = y / FRAY_LEVEL;
    float k = floor(level);
    float f = level - k;
    vec2 a = at + vec2(0.37, 0.71) * k;
    return mix(textureLod(uDetail, a, lod).r, textureLod(uDetail, a + vec2(0.37, 0.71), lod).r, f * f * (3.0 - 2.0 * f));
}

/** As in today's mist(): x: how much mist, y: blocks below the top, z: depth below the surface, w: a safe step in clear air. */
vec4 mist(vec3 p, float t, float climb) {
    float y = uCameraY + p.y;
    vec4 here = textureLod(uSurface, (p.xz - uMap.xy) / (TEXEL * vec2(textureSize(uSurface, 0))), 0.0);
    float under = here.r - y;
    deep = max(under, 0.0);
    fine = 0.5;
    if (here.b <= 0.0) return vec4(0.0, -1.0, -FUZZ - 1.0, max(-here.b, under < 0.0 ? 0.5 * -under / climb : 0.0));
    float depth = under * here.b;
    if (t < 700.0 && depth > -FUZZ - WISP && depth < SOFT + WISP) {
        float lod = max(log2(t * 0.011), 0.0);
        fine = fineAt(p.xz / FRAY_PERIOD, y, lod);
        depth += WISP * 2.4 * (fine - 0.5);
    }
    return vec4(here.g, max(here.a - y, 0.0), depth, max(-0.7 * (under + FUZZ) / climb, 0.0));
}

void main() {
    vec2 uv = gl_FragCoord.xy / uViewSize;
    vec2 ndc = uv * 2.0 - 1.0;
    vec3 dir;
    fragColor = vec4(0.0);
    float limit = beginRay(uv, ndc, dir);
    float shown = 1.0 - uInBiomeFog;
    vec2 span = boxSpan(dir);
    span.y = min(min(span.y, limit), FAR);
    if (span.y <= span.x || shown <= 0.004) return;

    vec3 ambient = skyLight(uAmbient, uLightColor, SKY_ABOVE);
    vec3 sky = MIST * hueShare(ambient, SKY_TINT);
    float towards = dot(dir, uLightDir);
    vec3 sun = MIST * SUN_SHARE_MIST * sunLight * min(0.6 * phase(towards, 0.55) + 0.4 * phase(towards, -0.25), FORWARD_MOST);
    vec3 night = NIGHT_LIGHT * uGlow;
    vec2 mapSize = TEXEL * vec2(textureSize(uSurface, 0));

    float climb = max(abs(dir.y), 0.5);
    float t = span.x;
    float before = t;
    vec4 last = vec4(0.0, 0.0, -1.0e3, 0.0);
    vec2 lastWay = vec2(0.0, 0.5);
    vec3 colour = vec3(0.0);
    float transmittance = 1.0;
    float firstHit = -1.0;
    for (int i = 0; i < STEPS; i++) {
        vec4 here = mist(dir * t, t, climb);
        if (i > 0 && last.z <= -FUZZ && here.z > -FUZZ) {
            // Back to where its haze or its outline begins, so that every pixel starts at much the same place.
            float a = before;
            bool side = last.y < 0.0;
            for (int k = 0; k < (side ? 4 : 2); k++) {
                float to = 0.5 * (a + t);
                vec4 there = mist(dir * to, to, climb);
                if (there.z > -FUZZ) {
                    t = to;
                    here = there;
                } else {
                    a = to;
                    last = there;
                }
            }
            if (last.y >= 0.0 && last.z > -1.0e3) {
                t = a + (t - a) * (last.z + FUZZ) / (last.z - here.z);
                here = mist(dir * t, t, climb);
                here.z = 0.01 - FUZZ;
            }
            before = a;
        }
        vec2 way = vec2(deep, fine);
        if (max(last.z, here.z) > -FUZZ && max(last.x, here.x) > 0.004) {
            float d = meanDensity(last.xyz, here.xyz) * mix(NEAR_CLEAR, 1.0, smoothstep(2.0, NEAR_RANGE, 0.5 * (before + t)));
            float alpha = 1.0 - exp(-d * EXTINCTION * (t - before));
            if (alpha > 0.0005) {
                if (firstHit < 0.0) firstHit = before;
                // The light half way along the stretch.
                vec3 middle = dir * mix(before, t, 0.5);
                vec3 lit = textureLod(uLight, (middle.xz - uMap.xy) / mapSize, 0.0).rgb;
                float below = 0.5 * (lastWay.x + way.x) / LIT_DEEP;
                float direct = below < 1.0 ? mix(lit.r, lit.g, below) : mix(lit.g, lit.b, min(0.5 * (below - 1.0), 1.0));
                // What the fine noise raises is lit, what it lowers is in shade.
                direct *= 0.7 + 0.6 * (lastWay.y + way.y) * 0.5;
                float open = exp(-0.5 * (max(last.y, 0.0) + max(here.y, 0.0)) / AMBIENT_DEPTH);
                colour += transmittance * alpha * rollOff(sky * mix(SKY_DEEP, SKY_TOP, open) + sun * direct + night);
                transmittance *= 1.0 - alpha;
            }
        }
        if (t >= span.y || transmittance < 0.02) break;
        float least = 1.5 + 0.014 * t;
        float dt = here.z > -FUZZ ? 1.6 * least : clamp(here.w, least, 12.0 * least + 4.0);
        if (i == 0) dt *= 0.25 + 0.75 * dither(gl_FragCoord.xy);
        before = t;
        last = here;
        lastWay = way;
        t = min(t + dt, span.y);
    }
    float alpha = 1.0 - transmittance;
    if (alpha < 0.004) return;
    float keep = shown * min(1.0, MAX_OPACITY / alpha);
    float haze = 1.0 - exp(-max(firstHit, 0.0) * 0.00022);
    fragColor = underClouds(vec4(colour, alpha) * keep, vec4(0.0), haze, vec4(0.0), vec3(0.0));
}
