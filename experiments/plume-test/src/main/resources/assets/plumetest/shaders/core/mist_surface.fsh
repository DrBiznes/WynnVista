#version 330
#extension GL_ARB_separate_shader_objects : require

// The mist's surface from above. r: its height, g: how much mist there is under it, 0 outside its outline,
// b: how many times a block below the surface counts for its depth, or outside the outline minus the blocks to it,
// a: the height of the top without billows, for the sky's light.

#include <plumetest:mist.glsl>
#include <plumetest:noise.glsl>

uniform sampler2D uTerrainMap;

layout(location = 0) out vec4 fragColor;

vec4 mistMap(vec2 at, out float past) {
    vec2 inside = clamp(at, vec2(0.5), uMap.zw - 0.5);
    past = length(at - inside);
    return textureLod(uTerrainMap, inside / vec2(uMap.z, 2.0 * uMap.w), 0.0);
}

float billow(vec3 p) {
    float n = 2.0 * noise(p) - 1.0;
    // A crease as sharp as the noise makes it is a line drawn on the mist.
    return sqrt(n * n + 0.03);
}

float lipAt(vec2 at) {
    vec2 inside = clamp(at, vec2(0.5), uMap.zw - 0.5);
    return textureLod(uTerrainMap, vec2(inside.x, inside.y + uMap.w) / vec2(uMap.z, 2.0 * uMap.w), 0.0).a * 255.0;
}

void main() {
    vec2 at = gl_FragCoord.xy * TEXEL;
    float outside;
    vec4 map = mistMap(at, outside);
    float area = map.a * (1.0 - smoothstep(0.0, SKIRT, outside));
    float top = map.r * 255.0 + map.b;
    if (area <= 0.004) {
        ivec2 texel = ivec2(clamp(at, vec2(0.5), uMap.zw - 0.5));
        float off = 0.9 * texelFetch(uTerrainMap, texel, 0).b * 127.5 - 2.0 * TEXEL;
        fragColor = vec4(map.r * 255.0, 0.0, -max(off, 1.0), map.r * 255.0);
        return;
    }
    float thin = smoothstep(0.0, 0.3, area);
    float calm = smoothstep(0.0, CALM_SHARE, map.g);
    float gone = FALL_FAR * clamp((map.g - CALM_SHARE) / (1.0 - CALM_SHARE), 0.0, 1.0);
    float spilt = smoothstep(0.0, LIP, gone);
    vec2 world = uNoiseOrigin + uMap.xy + at;
    vec2 place = world / PERIOD - WIND * uPhase;
    float lip = map.g > 0.0 ? lipAt(at) : top;
    float billows = 0.0;
    if (spilt < 1.0) {
        float lift = top / PERIOD - CHURN * uPhase / 8.0;
        float swell = noise(vec3(place, 0.31));
        float shape = 0.65 * billow(vec3(place * 2.0, lift * 2.0 + 0.5)) + 0.35 * billow(vec3(place * 4.0 + 0.37, lift * 4.0));
        billows = SWELL * (2.0 * swell - 1.0) * (1.0 - calm) + BILLOW * (2.0 * shape - 0.9) * mix(1.0, SPILL_BILLOW, calm);
        billows += PUFF * (2.0 * billow(vec3(place * 8.0 + 0.11, lift * 8.0)) - 0.8) * mix(1.0, 0.5, calm);
        float pooled = map.g > 0.0 ? smoothstep(0.0, 0.2 * CALM_SHARE, map.g) * (1.0 - smoothstep(3.0, 12.0, top - lip)) : 0.0;
        billows *= (1.0 - spilt) * (1.0 - POOL_FLAT * pooled);
    }
    float surface = top + billows;
    float sharp = 1.0;
    if (gone > 0.0) {
        // A fall's face comes down by a formula, so the way it has fallen follows from the way it is past the wall.
        float beyond = max(gone - LIP, 0.0);
        float face = lip - beyond * beyond / (2.0 * PLUNGE);
        float steep = beyond / PLUNGE;
        float drop = max(lip - max(face, top), 0.0);
        float age = gone / FALL_OUT + drop / FALL_FAST + FALL_SLOW * (1.0 - exp(-drop / FALL_EASE));
        float when = age / 64.0 - RUN * uPhase;
        float unused;
        vec2 runs = vec2(mistMap(at + vec2(3.0, 0.0), unused).g, mistMap(at + vec2(0.0, 3.0), unused).g) - map.g;
        vec2 share = runs * runs / max(dot(runs, runs), 1.0e-8);
        vec2 across = world / (32.0 * STRAND);
        float strands = share.x * (0.65 * noise(vec3(0.41, across.y, when)) + 0.35 * noise(vec3(0.77, across.y * 2.0, when * 2.0)))
                + share.y * (0.65 * noise(vec3(across.x, 0.83, when)) + 0.35 * noise(vec3(across.x * 2.0, 0.29, when * 2.0)));
        float between = 1.0 - smoothstep(0.34, 0.52, strands);
        float ragged = smoothstep(0.0, FALL_RAGGED, drop);
        float deep = 0.5 * gone / (32.0 * STRAND);
        float lump = share.x * (0.6 * noise(vec3(deep, 0.5 * across.y, when * 0.5 + 0.37)) + 0.4 * noise(vec3(2.0 * deep, across.y, when + 0.19)))
                + share.y * (0.6 * noise(vec3(0.5 * across.x, deep, when * 0.5 + 0.61)) + 0.4 * noise(vec3(across.x, 2.0 * deep, when + 0.53)));
        float foot = max(top - face, 0.0) / max(steep, 0.5);
        float splash = SPLASH * clamp(lip - top, 0.0, SPLASH_MOST) * exp(-foot / SPLASH_REACH);
        float bank = top + splash * (0.4 + 1.2 * lump);
        float inFall = max(smoothstep(-2.0, 2.0, face - bank), 1.0 - smoothstep(0.0, FOOT, foot));
        float spray = inFall * smoothstep(SPRAY_FROM, SPRAY_FULL, drop);
        float slope = sqrt(1.0 + steep * steep) * step(bank, face) + step(face, bank);
        float out_ = mix(FALL_CALM, FALL_BULGE, ragged) * (2.0 * lump - 1.0 + FALL_LEAN + SPRAY_OUT * spray)
                - STRAND_CUT * between * mix(0.4, 1.0, ragged);
        surface = mix(surface, max(bank, face) + out_ * min(slope, 4.0), spilt);
        thin = smoothstep(0.0, mix(0.3, SPRAY_EDGE, spray), area) * (1.0 - STRAND_VEIL * spilt * between);
        float dense = mix(SPILL_DENSE, FALL_DENSE * mix(1.0, SPRAY_THIN, spray), inFall);
        thin *= mix(1.0, mix(LIP_DENSE, dense, smoothstep(0.0, LIP_DEEP, drop)), spilt);
        sharp = mix(1.0, mix(FALL_SKIN, SPRAY_SKIN, spray) / slope, spilt);
        top = max(top + splash, face);
    }
    fragColor = vec4(surface, thin, sharp, top);
}
