#version 330
#extension GL_ARB_separate_shader_objects : require

// 18 vertices for every cuboid in the list: the three faces that can be turned to the camera.

#include <plumetest:cloud_blocks.glsl>

uniform sampler2D uList;         // r, g: a column, b: its lattice
uniform sampler2D uBake;         // the cover of each column, as today

layout(location = 0) out vec3 fragAt;                // place in the lattice
layout(location = 1) flat out vec4 fragLow;          // w: how much of the cuboid is there
layout(location = 2) flat out vec4 fragSize;         // w: the face: 0 x, 1 y, 2 z, and 3 more for the far side of the axis
layout(location = 3) flat out vec3 fragRandom;
layout(location = 4) out vec3 fragPlace;             // camera-relative

const float PUFF_YOUNG = 0.6;
const float SWELL = 0.07;
const float APPEAR = 0.025;
const vec2 CORNERS[6] = vec2[](vec2(0.0, 0.0), vec2(1.0, 0.0), vec2(1.0, 1.0), vec2(0.0, 0.0), vec2(1.0, 1.0), vec2(0.0, 1.0));

vec3 puffShape(vec3 r) {
    float side = 6.0 + 2.0 * r.y;
    if (r.x < 0.22) return vec3(side);
    if (r.x < 0.36) return vec3(4.0 + r.y);
    if (r.x < 0.56) return vec3(PUFF, 3.0 + 2.0 * r.y, 3.0 + 2.0 * r.z);
    if (r.x < 0.76) return vec3(3.0 + 2.0 * r.z, 3.0 + 2.0 * r.y, PUFF);
    if (r.x < 0.92) return vec3(side, 3.0 + r.z, 6.0 + 2.0 * r.z);
    return vec3(4.0 + r.z, PUFF, 4.0 + r.y);
}

void main() {
    gl_Position = vec4(0.0, 0.0, -1.0, 1.0);
    fragAt = fragRandom = fragPlace = vec3(0.0);
    fragLow = fragSize = vec4(0.0);
    int number = gl_VertexIndex / 18;
    int width = textureSize(uList, 0).x;
    vec3 entry = floor(texelFetch(uList, ivec2(number % width, number / width), 0).rgb * 255.0 + 0.5);
    vec2 column = entry.xy;
    vec4 baked = texelFetch(uBake, ivec2(column), 0);
    vec2 cover = entry.z < 0.5 ? baked.xy : baked.zw;
    if (cover.x <= 0.0) return;

    // As in puffAt() and walkFrom().
    vec3 origin = vec3(uNoiseOrigin.x + uCloudPhase * PERIOD, CELL - uLevels.y, uNoiseOrigin.y) - (entry.z < 0.5 ? vec3(0.0) : PUFF_SHIFT);
    vec2 cell = column + COLUMNS * round((origin.xz / PUFF - column) / COLUMNS);
    vec3 seed = vec3(column, 3.0 + 17.0 * entry.z);
    vec3 grow = hash3(seed + 60.0);
    vec3 place = hash3(seed + 91.0);
    vec3 size = puffShape(grow) * mix(PUFF_YOUNG, 1.0, clamp(cover.x / SWELL, 0.0, 1.0));
    vec3 low;
    low.xz = cell * PUFF + (PUFF - size.xz) * place.xz;
    low.y = CELL * step(0.5, cover.y) + floor(3.0 * place.y);

    int axis = (gl_VertexIndex % 18) / 6;
    vec2 corner = CORNERS[gl_VertexIndex % 6];
    bool far = origin[axis] > low[axis] + size[axis];
    if (!far && origin[axis] >= low[axis]) return;
    vec3 unit;
    unit[axis] = far ? 1.0 : 0.0;
    unit[(axis + 1) % 3] = corner.x;
    unit[(axis + 2) % 3] = corner.y;
    fragAt = low + size * unit;
    fragPlace = fragAt - origin;
    fragLow = vec4(low, smoothstep(0.0, APPEAR, cover.x));
    fragSize = vec4(size, float(axis) + (far ? 3.0 : 0.0));
    fragRandom = hash3(seed);
    gl_Position = uViewProjection * vec4(fragPlace, 1.0);
}
