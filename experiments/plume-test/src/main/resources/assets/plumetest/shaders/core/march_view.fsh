#version 330
#extension GL_ARB_separate_shader_objects : require

// Today's method: the plume marched for each pixel of the view, or of a smaller copy of it.

#include <plumetest:plume_frame.glsl>
#include <plumetest:plume_smoke.glsl>
#include <plumetest:depth.glsl>

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 uv = gl_FragCoord.xy / uTarget.xy;
    vec2 ndc = uv * 2.0 - 1.0;
    fragColor = march(viewRay(ndc), sceneDistance(uv, ndc), uLightDir.w > 1.0 ? evenDither(gl_FragCoord.xy) : dither(gl_FragCoord.xy));
}
