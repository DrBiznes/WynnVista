// The islands in the Sky Islands void as models. Their shapes and colours are those of today's sky_islands_void.fsh.

layout(std140) uniform Effect {
    vec3 uLevels;
    vec2 uAreaMin;
    vec2 uAreaMax;
    float uSkirt;
    vec2 uNoiseOrigin;
    float uPhase;
    float uCloudPhase;
    float uGlow;
    vec4 uRows;
    float uGas;
    float uStars;
    mat4 uViewProjection;    // clip space from camera-relative blocks
    float uPixelAngle;       // between the rays of two neighbouring pixels
};

const int TEXELS = 1024;
const int ISLES = 3;
const float ISLE_CELL = 4.0;
const float ISLE_TOP[ISLES] = float[](300.0, 420.0, 620.0);
const float ISLE_HEIGHT[ISLES] = float[](75.0, 100.0, 160.0);
