#version 330
#extension GL_ARB_separate_shader_objects : require

#include <plumetest:effect_scene.glsl>
#include <plumetest:cloud_blocks.glsl>

uniform sampler2D uSceneDepth;

layout(location = 0) in vec3 fragAt;
layout(location = 1) flat in vec4 fragLow;
layout(location = 2) flat in vec4 fragSize;
layout(location = 3) flat in vec3 fragRandom;
layout(location = 4) in vec3 fragPlace;

layout(location = 0) out vec4 fragColor;

const vec3 VIOLET = vec3(0.46, 0.17, 0.95);
const vec3 CLOUD_WHITE = vec3(0.97, 0.97, 0.99);
const vec3 CLOUD_ROSE = vec3(0.98, 0.91, 0.95);
const vec3 CLOUD_BLUE = vec3(0.89, 0.94, 1.0);
const vec3 CLOUD_BLUSH = vec3(0.96, 0.80, 0.90);
const vec3 NIGHT_LIGHT = vec3(0.11, 0.10, 0.17);
const float CLEAR = 1.0;
const float CLEAR_FAR = 5.0;
const float OPACITY = 0.88;             // only the nearest cuboid is drawn, so it hides more than one of today's

float withinArea(vec2 at) {
    vec2 inside = min(at - uAreaMin, uAreaMax - at);
    return smoothstep(0.0, EDGE, min(inside.x, inside.y));
}

void main() {
    float t = length(fragPlace);
    // The terrain of Distant Horizons isn't in the depth buffer.
    if (uTarget.z > 1.5) {
        float terrain = texelFetch(uSceneDepth, ivec2(gl_FragCoord.xy), 0).r;
        if (terrain > 0.0 && terrain < t) discard;
    }
    float alpha = OPACITY * fragLow.w * smoothstep(CLEAR, CLEAR_FAR, t) * (1.0 - smoothstep(CELLS_NEAR, CELLS_FAR, t))
            * max(withinArea(fragPlace.xz), 1.0 - uSkirt);
    if (alpha < 0.004) discard;
    int axis = int(fragSize.w + 0.5) % 3;
    bool level = axis == 1;
    bool under = level && fragSize.w < 2.5;
    float face = level ? (under ? 0.74 : 1.0) : (axis == 0 ? 0.9 : 0.84);
    vec3 texel = floor(clamp(fragAt, fragLow.xyz + 0.001, fragLow.xyz + fragSize.xyz - 0.001) * 2.0);
    vec3 albedo = fragRandom.z < 0.62 ? CLOUD_WHITE : (fragRandom.z < 0.82 ? CLOUD_ROSE : CLOUD_BLUE);
    if (under) {
        albedo = mix(albedo, CLOUD_BLUSH, 0.7);
    } else if (!level) {
        float along = axis == 0 ? texel.z : texel.x;
        float foot = hash3(vec3(along, fragRandom.xy * 40.0)).x < 0.5 ? 1.0 : 1.5;
        if (fragAt.y - fragLow.y < foot) albedo = mix(albedo, CLOUD_BLUSH, 0.55);
    }
    if (hash3(texel + fragRandom * 40.0).x < 0.75) albedo *= 0.955;
    vec3 lit = lightOn(skyLight(uAmbient, uLightColor, 0.0), 0.9, 0.35, vec3(0.0));
    vec3 colour = albedo * face * (lit + NIGHT_LIGHT * uGlow) + VIOLET * (under ? 0.05 : 0.0) * uGlow;
    fragColor = underClouds(vec4(colour, 1.0) * alpha, vec4(0.0), 1.0 - exp(-t * 0.00022), vec4(0.0), vec3(0.0));
}
