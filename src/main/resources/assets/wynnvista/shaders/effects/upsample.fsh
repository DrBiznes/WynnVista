#version 330 core

// Composites an effect that was ray-marched at reduced resolution. Each pixel compares its own terrain
// distance with the distance each low-resolution neighbour was marched to: where they agree the result is
// smoothly interpolated, and at terrain edges only the neighbours that match are used, so smoke neither
// leaks over nearer terrain nor leaves a halo behind it.
//
// Behind something full of holes (a fence, bars, vines, leaves) a pixel that looks through a hole often has no
// neighbour that does: all four marches around it ended at the lattice. The marches one texel further out are
// then looked through for one that went as far, and a pixel that finds none among the sixteen is left to be
// marched by itself (halfCovers() in scene.glsl). Taking the best of the four regardless, as was done first,
// gave a pixel through a hole no mist and a thin bar the mist behind it, and under a shader pack that shifts
// the scene every frame which pixels those were changed every frame: the mist flickered through every fence
// in front of it.

#include "scene.glsl"

uniform sampler2D uLowColor;
uniform float uMarkCovered;     // 1 while the stencil takes down the pixels this pass covers: one with nothing to draw is then written, as nothing, and not discarded

out vec4 fragColor;

/** The effect on this pixel as the low-resolution marches around it have it, for terrain `here` blocks away. */
vec4 marched(vec2 uv, float here) {
    ivec2 size = textureSize(uLowColor, 0);
    vec2 p = uv * vec2(size) - 0.5;
    ivec2 base = ivec2(floor(p));
    vec2 f = fract(p);

    float same = 0.08 * here + 1.0;
    vec4 blended = vec4(0.0);
    vec4 matching = vec4(0.0);
    float matched = 0.0;
    vec4 best = vec4(0.0);
    float bestDifference = INF;
    bool agree = true;
    for (int i = 0; i < 4; i++) {
        ivec2 o = ivec2(i & 1, i >> 1);
        ivec2 texel = clamp(base + o, ivec2(0), size - 1);
        vec4 colour = texelFetch(uLowColor, texel, 0);
        float difference = abs(min(texelFetch(uLowDistance, texel, 0).r, 1.0e5) - here);
        if (difference < bestDifference) {
            bestDifference = difference;
            best = colour;
        }
        float weight = (o.x == 0 ? 1.0 - f.x : f.x) * (o.y == 0 ? 1.0 - f.y : f.y);
        if (difference > same) {
            agree = false;
        } else {
            matching += colour * (weight + 0.02);
            matched += weight + 0.02;
        }
        blended += colour * weight;
    }
    if (agree) return blended;
    if (matched > 0.0) return matching / matched;
    // None of the four went as far as this pixel's terrain, or all went further: the twelve around them.
    for (int i = 0; i < 16; i++) {
        ivec2 o = ivec2(i & 3, i >> 2) - 1;
        if (o.x >= 0 && o.x <= 1 && o.y >= 0 && o.y <= 1) continue;
        ivec2 texel = base + o;
        if (texel.x < 0 || texel.y < 0 || texel.x >= size.x || texel.y >= size.y) continue;
        float difference = abs(min(texelFetch(uLowDistance, texel, 0).r, 1.0e5) - here);
        if (difference > same) continue;
        vec2 away = vec2(o) - f;
        float weight = 1.0 / (0.25 + dot(away, away));
        matching += texelFetch(uLowColor, texel, 0) * weight;
        matched += weight;
    }
    return matched > 0.0 ? matching / matched : best;
}

void main() {
    vec2 uv = gl_FragCoord.xy / uViewSize;
    vec2 ndc = uv * 2.0 - 1.0;
    float near;
    float far;
    float nearShare;
    // A pixel none of the marches around it went as far as is marched by itself afterwards.
    if (!halfCovers(uv, ndc)) discard;
    // Along a terrain edge that a shader pack resolves over frames, each of the two surfaces on the pixel
    // takes the marches that match it, mixed by their shares of the pixel (sceneEdge() in scene.glsl).
    if (uEdges < 0.5) {
        fragColor = marched(uv, min(sceneDistance(uv, ndc), 1.0e5));
    } else if (sceneEdge(uv, ndc, near, far, nearShare)) {
        fragColor = edgeOnImage(uv, marched(uv, min(near, 1.0e5)), marched(uv, min(far, 1.0e5)), nearShare);
    } else {
        fragColor = marched(uv, min(near, 1.0e5));
    }
    if (fragColor.a < 0.002) {
        if (uMarkCovered < 0.5) discard;
        fragColor = vec4(0.0);
    }
}
