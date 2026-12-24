#version 330
#extension GL_ARB_separate_shader_objects : require

// The islands' faces, read from a list that is made once: six vertices each.

#include <plumetest:isles.glsl>

uniform sampler2D uQuads;        // two texels each: x, z and size in cells; upper and lower edge in sixteenths of the height, direction, level
uniform sampler2D uPlaces;       // by instance: where the island is, xy: camera-relative blocks, zw: its first cell

layout(location = 0) out vec3 fragPlace;
layout(location = 1) out vec2 fragCell;
layout(location = 2) out float fragDown;
layout(location = 3) flat out ivec2 fragKind;        // direction and level

const vec2 CORNERS[6] = vec2[](vec2(0.0, 0.0), vec2(1.0, 0.0), vec2(1.0, 1.0), vec2(0.0, 0.0), vec2(1.0, 1.0), vec2(0.0, 1.0));
const float NEAR = 1.0;

void main() {
    int number = gl_VertexIndex / 6 * 2;
    int width = textureSize(uQuads, 0).x;
    ivec2 at = ivec2(number % width, number / width);
    vec4 area = texelFetch(uQuads, at, 0);
    vec4 kind = texelFetch(uQuads, at + ivec2(1, 0), 0);
    vec4 island = texelFetch(uPlaces, ivec2(gl_InstanceIndex % 256, gl_InstanceIndex / 256), 0);
    vec2 corner = CORNERS[gl_VertexIndex % 6];
    int direction = int(kind.z + 0.5);
    int isle = int(kind.w + 0.5);
    vec2 cell = area.xy + (direction == 0 ? corner * area.zw : corner.x * area.zw);
    fragDown = (direction == 0 ? 0.0 : mix(kind.x, kind.y, corner.y)) / 16.0;
    fragCell = island.zw + cell;
    fragKind = ivec2(direction, isle);
    fragPlace.xz = island.xy + cell * ISLE_CELL;
    fragPlace.y = uLevels.x - ISLE_TOP[isle] - ISLE_HEIGHT[isle] * fragDown;
    gl_Position = uViewProjection * vec4(fragPlace, 1.0);
    // No far plane: the void is deeper than the game draws.
    gl_Position.z = NEAR;
}
