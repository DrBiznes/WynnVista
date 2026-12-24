#version 330
#extension GL_ARB_separate_shader_objects : require

// Puts the saved pictures on the view.

#include <plumetest:plume_frame.glsl>
#include <plumetest:depth.glsl>
#include <plumetest:plume_composite.glsl>
#include <plumetest:saved_picture.glsl>

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(uSceneDepth, 0));
    vec2 ndc = uv * 2.0 - 1.0;
    float limit = sceneDistance(uv, ndc);
    fragColor = savedSmoke(viewRay(ndc), limit);
    if (fragColor.a < 0.002) discard;
}
