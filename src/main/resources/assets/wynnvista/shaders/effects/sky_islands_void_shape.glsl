// Shared by the Sky Islands void and its bake (sky_islands_void_bake.fsh): the layers of the pixel-art sky under
// the islands, where each lies, its pixels and its colours. Include after scene.glsl.
//
// The void is a painted night sky seen from above: far below the floor of the box a deep layer of dark violet
// with a nebula of banded gas, stars, flaring stars, a few spiral galaxies and now and then a shooting star; above
// it a veil of pale gas; above that two layers of cloud banks, purple and then pink, drawn in flat bands like
// pixel art. Each layer is a plane at its own depth, so they slide against each other as the camera moves. The
// bake draws every layer once a frame, a texel per pixel of the art; the effect reads one texel per layer.

uniform vec3 uLevels;           // x: where the void begins, camera-relative
uniform vec2 uAreaMin;          // the void's own box along the ground, x and z, camera-relative
uniform vec2 uAreaMax;
uniform float uSkirt;           // 1 where the floor runs on past that box to the horizon, 0 where it ends at it
uniform vec2 uNoiseOrigin;      // the camera's place within one repeat of the deepest layers, in blocks
uniform float uPhase;           // 0..1 over the time after which the moving patterns repeat
uniform float uCloudPhase;      // the same for the cloud banks, which drift more slowly
uniform float uGlow;            // 1 at night, less by day

const float PERIOD = 8192.0;            // blocks per repeat of the deep layers; SkyIslandsVoid.NOISE_PERIOD
const int LAYERS = 4;                   // deep sky, veil, far banks, near banks; SkyIslandsVoid.LAYERS
const int TEXELS = 1024;                 // pixels of the art per repeat of a layer, each way; SkyIslandsVoid.TEXELS
// Blocks below where the void begins that each layer lies, and the side of one of its pixels. A layer repeats
// every TEXELS of them, which divides PERIOD, so the camera's place in PERIOD places it too.
const float LAYER_DEPTH[LAYERS] = float[](900.0, 560.0, 260.0, 120.0);
const float LAYER_CELL[LAYERS] = float[](8.0, 8.0, 4.0, 4.0);
const float EDGE = 96.0;                // blocks from the sides of the box over which everything fades out

/** 0..1 hash of a 3D point. */
vec3 hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}

/** How far a layer has drifted, in blocks: the banks with the wind, the rest hardly at all. */
vec2 layerDrift(int layer) {
    float repeat = float(TEXELS) * LAYER_CELL[layer];
    // Whole repeats per cycle of the phase, so its wrap from 1 to 0 is not seen.
    if (layer == 1) return vec2(1.0, 1.0) * uPhase * repeat;
    if (layer == 2) return vec2(1.0, 0.0) * uCloudPhase * repeat;
    if (layer == 3) return vec2(2.0, 1.0) * uCloudPhase * repeat;
    return vec2(0.0);
}
