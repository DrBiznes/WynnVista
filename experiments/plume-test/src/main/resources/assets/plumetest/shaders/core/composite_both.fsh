#version 330
#extension GL_ARB_separate_shader_objects : require

// Between the distances at which only one of them is used: the saved pictures and a smaller march, blended.

#include <plumetest:plume_frame.glsl>
#include <plumetest:depth.glsl>
#include <plumetest:plume_composite.glsl>
#include <plumetest:saved_picture.glsl>
#include <plumetest:low_smoke.glsl>

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(uSceneDepth, 0));
    vec2 ndc = uv * 2.0 - 1.0;
    float limit = sceneDistance(uv, ndc);
    fragColor = mix(lowSmoke(uv, limit, length(uVentGlow.xyz) + uShapeScroll.x, uLightDir.w > 0.5), savedSmoke(viewRay(ndc), limit), uFade.x);
    if (fragColor.a < 0.002) discard;
}
