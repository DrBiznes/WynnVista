// The Realistic smoke plume of WynnVista 2.3.0 (scene.glsl, plume_shape.glsl, smoke_plume.fsh) without the
// shader pack, cloud and fog probe parts, which neither side of the test has.

const float NOISE_SIZE = 32.0;
const float NOISE_PERIOD = 1280.0;
const float EXTINCTION = 0.05;
#ifdef LEAN
const int COARSE_STEPS = 14;
#else
const int COARSE_STEPS = 32;
#endif

uniform sampler2D uNoise;        // the 32x32x32 noise as 8x4 slices, each with a one texel border that wraps

/** Two bilinear reads in place of one trilinear: Minecraft's graphics API has 2D textures only. */
float noise(vec3 p) {
    p = fract(p) * NOISE_SIZE;
    vec3 cell = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 inSlice = cell.xy + f.xy + 1.5;
    float next = mod(cell.z + 1.0, NOISE_SIZE);
    vec2 a = vec2(mod(cell.z, 8.0), floor(cell.z / 8.0)) * 34.0 + inSlice;
    vec2 b = vec2(mod(next, 8.0), floor(next / 8.0)) * 34.0 + inSlice;
    vec2 size = vec2(272.0, 136.0);
    return mix(textureLod(uNoise, a / size, 0.0).r, textureLod(uNoise, b / size, 0.0).r, f.z);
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

#ifdef LEAN
/** smoothstep(0.0, 0.26, fbm(p) - threshold), without the finer octaves where they cannot change it. */
float billows(vec3 p, int octaves, float threshold) {
    float sum = 0.0;
    float weight = 0.5;
    float left = 1.0 - exp2(-float(octaves));
    float total = left;
    for (int i = 0; i < octaves; i++) {
        sum += weight * noise(p);
        left -= weight;
        if (sum + left <= threshold * total) return 0.0;
        if (sum >= (threshold + 0.26) * total) return 1.0;
        weight *= 0.5;
        p = p * 2.0 + vec3(0.37, 0.11, 0.73);
    }
    return smoothstep(0.0, 0.26, sum / total - threshold);
}
#endif

float dither(vec2 pixel) {
    vec3 p = fract(vec3(pixel.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

vec4 column(vec3 q) {
    float u = q.y / uShapeScroll.x;
    if (u <= 0.0 || u >= 1.0) return vec4(2.0, u, 0.0, 0.0);
    vec2 off = q.xz - uDriftSteps.xy * u * u;
    return vec4(length(off) / mix(uShapeScroll.y, uShapeScroll.z, pow(u, 0.85)), u, off);
}

float density(vec3 q, int octaves) {
    vec4 c = column(q);
    float r = c.x;
    float u = c.y;
    if (r >= 1.0) return 0.0;
    float threshold = r * r * 0.62 + u * 0.16 + smoothstep(0.55, 1.0, u) * 0.5 - 0.02;
    if (threshold >= 1.0) return 0.0;
    vec3 s = vec3(c.z, q.y - uShapeScroll.w, c.w) / NOISE_PERIOD;
    float wide = smoothstep(0.04, 0.4, u);
#ifdef LEAN
    // Today's smoke changes from small to wide billows over a third of its height by reading both.
    if (wide <= 0.0 || wide >= 1.0) {
        return billows(wide <= 0.0 ? s * 4.0 : s + vec3(0.5), octaves, threshold) * smoothstep(0.0, 0.025, u) * mix(1.0, 0.4, u);
    }
#endif
    float n = 0.0;
    if (wide < 1.0) n += (1.0 - wide) * fbm(s * 4.0, octaves);
    if (wide > 0.0) n += wide * fbm(s + vec3(0.5), octaves);
    float d = smoothstep(0.0, 0.26, n - threshold);
    return d * smoothstep(0.0, 0.025, u) * mix(1.0, 0.4, u);
}

/** Premultiplied smoke along a unit ray from the camera, ended at `limit` blocks. */
vec4 march(vec3 dir, float limit, float offset) {
    vec3 inv = 1.0 / dir;
    vec3 lowest = uVentGlow.xyz + vec3(-uShapeScroll.z, 0.0, -uShapeScroll.z);
    vec3 highest = uVentGlow.xyz + vec3(uDriftSteps.x + uShapeScroll.z, uShapeScroll.x, uDriftSteps.y + uShapeScroll.z);
    vec3 a = lowest * inv;
    vec3 b = highest * inv;
    vec3 lo = min(a, b);
    vec3 hi = max(a, b);
    vec2 span = vec2(max(max(lo.x, lo.y), max(lo.z, 0.0)), min(min(min(hi.x, hi.y), hi.z), limit));
    if (span.y <= span.x) return vec4(0.0);

    float coarse = (span.y - span.x) / float(COARSE_STEPS);
    float enter = -1.0;
    float leave = -1.0;
    for (int i = 0; i < COARSE_STEPS; i++) {
        float t = span.x + (float(i) + 0.5) * coarse;
        if (column(dir * t - uVentGlow.xyz).x < 1.0) {
            if (enter < 0.0) enter = t;
            leave = t;
        }
    }
    if (enter < 0.0) return vec4(0.0);
    float t0 = max(span.x, enter - coarse);
    float t1 = min(span.y, leave + coarse);

    int steps = int(uDriftSteps.z);
    int octaves = int(uDriftSteps.w);
    int lightOctaves = min(octaves, 2);
    float dt = max((t1 - t0) / float(steps), 1.5);
    float t = t0 + dt * offset;
    vec3 colour = vec3(0.0);
    float transmittance = 1.0;
    float firstHit = -1.0;
    float shade = 1.0;
    for (int i = 0; i < steps; i++) {
        if (t >= t1 || transmittance < 0.03) break;
        vec3 q = dir * t - uVentGlow.xyz;
        float d = density(q, octaves);
        if (d > 0.003) {
            if (firstHit < 0.0) firstHit = t;
            float u = q.y / uShapeScroll.x;
            if (transmittance > 0.3) shade = exp(-density(q + uLightDir.xyz * 36.0, lightOctaves) * 1.6);
            vec3 albedo = mix(vec3(0.66, 0.65, 0.64), vec3(0.97, 0.97, 0.98), smoothstep(0.0, 0.4, u));
            vec3 lit = albedo * (uAmbient.rgb * mix(0.85, 1.0, u) * (0.55 + 0.2 * shade)
                    + uLightColor.rgb * mix(0.22, 0.6, shade));
            lit += vec3(1.0, 0.34, 0.07) * uVentGlow.w * exp(-q.y / 20.0);
            float alpha = 1.0 - exp(-d * EXTINCTION * dt);
            colour += transmittance * alpha * lit;
            transmittance *= 1.0 - alpha;
        }
        t += dt;
    }
    float alpha = 1.0 - transmittance;
    if (alpha < 0.004) return vec4(0.0);
    float haze = 1.0 - exp(-max(firstHit, 0.0) * 0.00022);
    return vec4(mix(colour, uFog.rgb * alpha, haze), alpha);
}

/** Where a pixel's first sample is, for a march that is enlarged: the four pixels blended there have evenly spaced ones. */
float evenDither(vec2 pixel) {
    vec2 odd = mod(floor(pixel), 2.0);
    return (odd.x == odd.y ? odd.x * 0.5 : 0.25 + odd.x * 0.5) + 0.125;
}
