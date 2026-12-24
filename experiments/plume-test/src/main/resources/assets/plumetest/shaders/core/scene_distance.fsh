#version 330
#extension GL_ARB_separate_shader_objects : require

// Blocks to what is drawn on a pixel, by Minecraft or behind that by Distant Horizons; 0 for sky.

layout(std140) uniform Both {
    mat4 uNearInverse;
    mat4 uFarInverse;
    vec4 uSize;          // xy: pixels, z: 1 when clip depth runs 0..1
};

uniform sampler2D uNearDepth;
uniform sampler2D uFarDepth;

layout(location = 0) out float fragDistance;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float depth = texelFetch(uNearDepth, pixel, 0).r;
    bool near = depth > 0.0;
    if (!near) depth = texelFetch(uFarDepth, pixel, 0).r;
    if (depth <= 0.0) {
        fragDistance = 0.0;
        return;
    }
    vec4 at = vec4(gl_FragCoord.xy / uSize.xy * 2.0 - 1.0, uSize.z > 0.5 ? depth : depth * 2.0 - 1.0, 1.0);
    at = near ? uNearInverse * at : uFarInverse * at;
    fragDistance = length(at.xyz / at.w);
}
