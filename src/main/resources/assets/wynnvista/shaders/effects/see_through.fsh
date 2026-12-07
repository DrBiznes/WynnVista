#version 330 core

// The vanilla depth the world effects stop at, with glass taken out of it: one texel per texel of the depth.
//
// Translucent blocks write depth like any other, so an effect seen through a window stopped at the glass. A
// pixel is a translucent block where the depth just after the game drew its translucent blocks is nearer than
// the depth just before, and nothing drawn later (particles, clouds, the hand) is nearer still. There the
// depth from before is written, so the effect is marched on to what is behind the glass and drawn over it.
//
// Water is left as it is: an effect does not reach below the water, and the reflections of effects are drawn
// on it. Water is taken to be a translucent surface that is level and below the camera; a glass floor seen
// from above is too, and hides what is under it as before.

uniform sampler2D uFinal;     // the depth the effects read otherwise
uniform sampler2D uBefore;    // the depth just before the game drew its translucent blocks
uniform sampler2D uAfter;     // and just after
uniform mat4 uSceneInverse;   // vanilla NDC -> camera-relative world
uniform vec2 uSceneDepthParams;  // as in scene.glsl: x: the depth's far (clear) value, y: 1 when depth is NDC z directly

layout(location = 0) out vec4 fragColor;

const float LEVEL = 0.8;      // share of a surface's normal that is upright, for it to be taken as level

vec3 pointAt(ivec2 texel, vec2 size) {
    vec2 ndc = (vec2(texel) + 0.5) / size * 2.0 - 1.0;
    float depth = texelFetch(uAfter, texel, 0).r;
    vec4 p = uSceneInverse * vec4(ndc, uSceneDepthParams.y > 0.5 ? depth : depth * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}

/**
 * The step to the neighbour on the same surface along one axis: of the two on either side, the one nearer
 * to the pixel, so that a pixel on a surface's edge does not take the surface behind it for its own.
 */
vec3 along(ivec2 texel, ivec2 step, vec3 here, vec2 size) {
    ivec2 last = ivec2(size) - 1;
    vec3 ahead = pointAt(clamp(texel + step, ivec2(0), last), size) - here;
    vec3 behind = here - pointAt(clamp(texel - step, ivec2(0), last), size);
    return dot(ahead, ahead) < dot(behind, behind) ? ahead : behind;
}

void main() {
    ivec2 texel = ivec2(gl_FragCoord.xy);
    float final = texelFetch(uFinal, texel, 0).r;
    float after = texelFetch(uAfter, texel, 0).r;
    float before = texelFetch(uBefore, texel, 0).r;
    fragColor = vec4(final, 0.0, 0.0, 1.0);
    // Something was drawn over the translucent blocks here, or there are none.
    // (Minecraft's depth is reversed: nearer is larger, unless uSceneDepthParams.x says otherwise.)
    if (final != after || (uSceneDepthParams.x > 0.5 ? after >= before : after <= before)) return;
    vec2 size = vec2(textureSize(uAfter, 0));
    vec3 here = pointAt(texel, size);
    vec3 facing = cross(along(texel, ivec2(1, 0), here, size), along(texel, ivec2(0, 1), here, size));
    bool level = abs(facing.y) >= LEVEL * length(facing);
    if (level && here.y < 0.0) return;
    fragColor.r = before;
}
