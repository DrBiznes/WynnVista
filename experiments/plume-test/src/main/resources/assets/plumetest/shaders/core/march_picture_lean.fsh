#version 330
#extension GL_ARB_separate_shader_objects : require

// A tile of the saved picture: the plume as seen from where the camera was when the picture was begun. It is
// not cut off by terrain, which is done when the picture is put on the view.

// The same smoke with less work, see LEAN in plume_smoke.glsl.
#define LEAN

#include <plumetest:plume_frame.glsl>
#include <plumetest:plume_smoke.glsl>

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 ndc = gl_FragCoord.xy / uTarget.xy * 2.0 - 1.0;
    fragColor = march(normalize(unproject(vec3(ndc, 1.0))), INF, dither(gl_FragCoord.xy));
}
