// What a frame, or a saved picture, of the plume is drawn with.

layout(std140) uniform PlumeFrame {
    mat4 uInverse;       // clip space of the target's camera -> camera-relative world
    vec4 uTarget;        // xy: size in pixels of the target being marched, z: 1 when depth is 0 at the far plane, 2 when it is a distance, w: 1 when clip depth runs 0..1
    vec4 uVentGlow;      // xyz: vent relative to the camera, w: lava glow
    vec4 uShapeScroll;   // x: height, y: radius at the vent, z: radius at the top, w: blocks the noise has risen
    vec4 uDriftSteps;    // xy: how far the top has blown, z: samples, w: noise octaves
    vec4 uLightDir;      // w: 1 where the march is smoothed when it is enlarged
    vec4 uLightColor;
    vec4 uAmbient;
    vec4 uFog;           // rgb: colour of distant haze, w: 1 to stop at terrain
};

const float INF = 1.0e9;

vec3 unproject(vec3 ndc) {
    vec4 p = uInverse * vec4(ndc, 1.0);
    return p.xyz / p.w;
}
