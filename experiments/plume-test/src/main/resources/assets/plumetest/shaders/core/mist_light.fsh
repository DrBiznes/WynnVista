#version 330
#extension GL_ARB_separate_shader_objects : require

// The share of the sun's light that reaches the mist's surface (r), LIT_DEEP blocks below it (g) and three times
// as deep (b).

#include <plumetest:mist.glsl>

uniform sampler2D uSurface;

const float THICKER = 1.4;              // for the small billows the surface map does not have

layout(location = 0) out vec4 fragColor;

float reaching(vec3 from, vec2 size) {
    float depth = 0.0;
    float far = 0.0;
    for (int i = 0; i < 5; i++) {
        float stretch = 4.0 * exp2(0.65 * float(i));
        vec3 p = from + uLightDir * (far + 0.6 * stretch);
        vec4 there = textureLod(uSurface, p.xz / (TEXEL * size), 0.0);
        depth += there.g * densityAt((there.r - p.y) * max(there.b, 0.0)) * stretch;
        far += stretch;
    }
    return 0.75 * exp(-THICKER * SHADE * depth) + 0.25 * exp(-0.25 * THICKER * SHADE * depth);
}

void main() {
    vec4 here = texelFetch(uSurface, ivec2(gl_FragCoord.xy), 0);
    vec2 size = vec2(textureSize(uSurface, 0));
    vec3 p = vec3(gl_FragCoord.x * TEXEL, here.r, gl_FragCoord.y * TEXEL);
    fragColor = vec4(reaching(p, size), reaching(p - vec3(0.0, LIT_DEEP, 0.0), size),
            reaching(p - vec3(0.0, 3.0 * LIT_DEEP, 0.0), size), 1.0);
}
