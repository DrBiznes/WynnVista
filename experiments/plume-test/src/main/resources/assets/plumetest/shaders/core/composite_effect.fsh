#version 330
#extension GL_ARB_separate_shader_objects : require

// Puts an effect that was drawn smaller on the view.

#include <plumetest:effect_scene.glsl>
#include <plumetest:effect_depth.glsl>
#include <plumetest:low_smoke.glsl>

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(uSceneDepth, 0));
    vec2 ndc = uv * 2.0 - 1.0;
    fragColor = lowSmoke(uv, sceneDistance(uv, ndc), boxSpan(viewRay(ndc)).y, uQuality.w > 0.5);
    if (fragColor.a < 0.002) discard;
}
