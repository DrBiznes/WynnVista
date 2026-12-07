// Shared by the Sky Islands void and its bake (sky_islands_void_bake.fsh): the layers of the pixel-art sky under
// the islands, where each lies, its pixels and its colours. Include after scene.glsl.
//
// The void is a painted night sky seen from above: far below the floor of the box a deep layer of dark violet
// with a nebula of banded gas and, far apart, a bright star or a spiral galaxy; above
// it a veil of pale gas; above that two layers of cloud banks, purple and then pink, drawn in flat bands like
// pixel art. Each layer is a plane at its own depth, so they slide against each other as the camera moves.
// Between the layers float three levels of islands, dark against the sky: a flat top and, under it, rock that
// narrows in steps to the spikes under its thickest parts, like the islands of the Void below Ahmsord. The bake
// draws every layer once a frame, a texel per pixel of the art, and how thick each level of islands is in one
// more; the effect reads the layers' texels and walks down through the islands.

uniform vec3 uLevels;           // x: where the void begins, camera-relative
uniform vec2 uAreaMin;          // the void's own box along the ground, x and z, camera-relative
uniform vec2 uAreaMax;
uniform float uSkirt;           // 1 where the floor runs on past that box to the horizon, 0 where it ends at it
uniform vec2 uNoiseOrigin;      // the camera's place within one repeat of the deepest layers, in blocks
uniform float uPhase;           // 0..1 over the time after which the moving patterns repeat
uniform float uCloudPhase;      // the same for the cloud banks, which drift more slowly
uniform float uGlow;            // 1 at night, less by day
// The parts of the void switched on in the config (SkyIslandsVoid.parts()). A layer that is off is not in the bake:
// the layers in use are stacked with no gap, and uRows says which band of the bake holds each.
uniform vec4 uRows;             // band of the veil, the far banks, the near banks and the islands; -1 for one that is off
uniform float uGas;             // 1 with the deep sky's gas
uniform float uStars;           // 1 with its bright stars and galaxy

const float PERIOD = 8192.0;            // blocks per repeat of the deep layers; SkyIslandsVoid.NOISE_PERIOD
const int LAYERS = 4;                   // deep sky, veil, far banks, near banks; SkyIslandsVoid.LAYERS
const int TEXELS = 1024;                 // pixels of the art per repeat of a layer, each way; SkyIslandsVoid.TEXELS
// Blocks below where the void begins that each layer lies, and the side of one of its pixels. A layer repeats
// every TEXELS of them, which divides PERIOD, so the camera's place in PERIOD places it too.
const float LAYER_DEPTH[LAYERS] = float[](900.0, 560.0, 260.0, 120.0);
const float LAYER_CELL[LAYERS] = float[](8.0, 8.0, 4.0, 4.0);
const int ISLES = 3;                    // levels of islands, the nearest first
const int ISLE_LAYER = LAYERS;          // the bake's layer that holds their thickness, one level per channel
const float ISLE_CELL = 4.0;            // side of one pixel of an island, in blocks
// Blocks below where the void begins that a level's tops lie, and how far its deepest spike hangs below them.
// All lie well below the cloud banks, which drift over them: the first two between the far banks and the veil,
// the last between the veil and the deep sky; none reaches a layer.
const float ISLE_TOP[ISLES] = float[](300.0, 420.0, 620.0);
const float ISLE_HEIGHT[ISLES] = float[](75.0, 100.0, 160.0);
const float EDGE = 96.0;                // blocks from the sides of the box over which everything fades out

/** 0..1 hash of a 3D point. */
vec3 hash3(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}

/**
 * The band of the bake that holds a layer, ISLE_LAYER for the islands; -1 for one whose part is switched off.
 * The deep sky is always there, at the bottom.
 */
int bakeRow(int layer) {
    return layer == 0 ? 0 : int(uRows[layer - 1]);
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
