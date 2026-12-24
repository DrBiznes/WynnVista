#version 330
#extension GL_ARB_separate_shader_objects : require

// Puts the saved pictures on the view. Each stands on a plane through the plume's middle, facing where the
// camera was when it was begun, so it shifts as the plume would when the camera moves a little.

#include <plumetest:plume_common.glsl>
#include <plumetest:depth.glsl>

uniform sampler2D uOlder;
uniform sampler2D uNewer;

layout(std140) uniform PlumeComposite {
    vec4 uFade;          // x: share of the effect that is drawn, y: share of the newer picture
    mat4 uOlderClip;     // camera-relative world, as the camera is now -> that picture's clip space
    mat4 uNewerClip;
    vec4 uOlderPlane;    // xyz: the plane's normal, w: its distance from the camera as it is now
    vec4 uNewerPlane;
};

layout(location = 0) out vec4 fragColor;

vec4 picture(sampler2D image, mat4 toClip, vec4 plane, vec3 dir, float limit) {
    float facing = dot(plane.xyz, dir);
    if (facing < 0.05) return vec4(0.0);
    float t = plane.w / facing;
    if (t <= 0.0) return vec4(0.0);
    vec4 clip = toClip * vec4(dir * t, 1.0);
    vec2 at = clip.xy / clip.w * 0.5 + 0.5;
    if (clip.w <= 0.0 || at.x <= 0.0 || at.y <= 0.0 || at.x >= 1.0 || at.y >= 1.0) return vec4(0.0);
    return textureLod(image, at, 0.0) * smoothstep(-20.0, 20.0, limit - t);
}

void main() {
    vec2 uv = gl_FragCoord.xy / vec2(textureSize(uSceneDepth, 0));
    vec2 ndc = uv * 2.0 - 1.0;
    vec3 dir = viewRay(ndc);
    float limit = sceneDistance(uv, ndc);
    fragColor = mix(picture(uOlder, uOlderClip, uOlderPlane, dir, limit),
            picture(uNewer, uNewerClip, uNewerPlane, dir, limit), uFade.y) * uFade.x;
    if (fragColor.a < 0.002) discard;
}
