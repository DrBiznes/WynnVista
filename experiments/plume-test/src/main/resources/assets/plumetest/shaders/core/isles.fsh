#version 330
#extension GL_ARB_separate_shader_objects : require

#include <plumetest:isles.glsl>

uniform sampler2D uThick;        // how thick each level's islands are, by cell

layout(location = 0) in vec3 fragPlace;
layout(location = 1) in vec2 fragCell;
layout(location = 2) in float fragDown;
layout(location = 3) flat in ivec2 fragKind;

layout(location = 0) out vec4 fragColor;     // a: 1 + the level, of 255

const float MURK = 0.0011;
const vec3 MURK_COLOUR = vec3(0.075, 0.052, 0.170);
const float SHARP = 0.9;
const float BLUR = 0.35;
const vec3 ISLE_TOP_COLOUR = vec3(0.05, 0.035, 0.09);
const vec3 ISLE_TOP_HIGH = vec3(0.17, 0.11, 0.25);
const vec3 ISLE_RIM = vec3(0.40, 0.23, 0.50);
const vec3 ISLE_SIDE_HIGH = vec3(0.055, 0.038, 0.105);
const vec3 ISLE_SIDE_LOW = vec3(0.22, 0.12, 0.32);
const vec3 ISLE_HAZE = vec3(0.16, 0.11, 0.33);
const float ISLE_FADE = 0.0014;

vec3 hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}

vec3 isleTop(float thick, ivec2 texel, int isle) {
    if (thick < 0.1) return ISLE_RIM;
    if (thick < 0.17) return mix(ISLE_TOP_COLOUR, ISLE_RIM, 0.45);
    float terrace = floor(min(thick, 0.99) * 5.0) / 4.0;
    vec3 colour = mix(ISLE_TOP_COLOUR, ISLE_TOP_HIGH, terrace);
    vec3 random = hash3(vec3(vec2(texel), 31.0 + float(isle)));
    return colour * (random.x < 0.22 ? 0.72 : random.x > 0.93 ? 1.25 : 1.0);
}

void main() {
    int isle = fragKind.y;
    float t = length(fragPlace);
    float fall = -fragPlace.y / t;
    float depth = ISLE_TOP[isle] + ISLE_HEIGHT[isle] * fragDown;
    vec3 colour;
    if (fragKind.x == 0) {
        ivec2 texel = ivec2(floor(fragCell)) & (TEXELS - 1);
        colour = isleTop(texelFetch(uThick, texel, 0)[isle], texel, isle);
    } else {
        float band = clamp(floor(fragDown * 16.0), 0.0, 15.0);
        colour = mix(ISLE_SIDE_HIGH, ISLE_SIDE_LOW, band / 16.0) * (mod(band, 2.0) < 0.5 ? 1.0 : 0.85);
    }
    float footprint = ISLE_CELL * fall / (t * uPixelAngle);
    float murk = 1.0 - exp(-MURK * depth * (1.0 / fall - 1.0)) * smoothstep(BLUR, SHARP, footprint);
    colour = mix(colour, ISLE_HAZE, 1.0 - exp(-ISLE_FADE * depth));
    fragColor = vec4(mix(colour, MURK_COLOUR, murk), (1.0 + float(isle)) / 255.0);
}
