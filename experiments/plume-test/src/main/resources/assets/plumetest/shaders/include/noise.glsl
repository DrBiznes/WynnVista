const float NOISE_SIZE = 32.0;

uniform sampler2D uNoise;        // the 32x32x32 noise as 8x4 slices, each with a one texel border that wraps

float noiseSlice(vec2 inSlice, float slice) {
    return textureLod(uNoise, (vec2(mod(slice, 8.0), floor(slice / 8.0)) * 34.0 + inSlice) / vec2(272.0, 136.0), 0.0).r;
}

/** Two bilinear reads in place of one trilinear: Minecraft's graphics API has 2D textures only. */
float noise(vec3 p) {
    p = fract(p) * NOISE_SIZE;
    vec3 cell = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 inSlice = cell.xy + f.xy + 1.5;
    return mix(noiseSlice(inSlice, cell.z), noiseSlice(inSlice, mod(cell.z + 1.0, NOISE_SIZE)), f.z);
}

float fbm(vec3 p, int octaves) {
    float sum = 0.0;
    float weight = 0.5;
    float total = 0.0;
    for (int i = 0; i < octaves; i++) {
        sum += weight * noise(p);
        total += weight;
        weight *= 0.5;
        p = p * 2.0 + vec3(0.37, 0.11, 0.73);
    }
    return sum / total;
}
