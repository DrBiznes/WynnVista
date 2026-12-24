// The square clouds over the Sky Islands void as real cuboids. Where they stand, their sizes and their colours
// are those of today's sky_islands_void_clouds.fsh.

layout(std140) uniform Effect {
    vec3 uLevels;
    vec2 uAreaMin;
    vec2 uAreaMax;
    float uSkirt;
    vec2 uNoiseOrigin;
    float uCloudPhase;
    vec3 uLightDir;
    vec3 uLightColor;
    vec3 uAmbient;
    float uGlow;
    mat4 uViewProjection;    // clip space from camera-relative blocks
};

const float PERIOD = 2048.0;
const float CELL = 4.0;
const float CELLS_NEAR = 220.0;
const float CELLS_FAR = 520.0;
const float EDGE = 96.0;
const float PUFF = 8.0;
const vec3 PUFF_SHIFT = vec3(4.5, 2.5, 4.5);
const float COLUMNS = PERIOD / PUFF;

vec3 hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}
