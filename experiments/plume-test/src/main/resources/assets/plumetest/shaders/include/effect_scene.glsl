// What scene.glsl gives WynnVista's effects, without the parts for shader packs, cloud mods and reflections.

layout(std140) uniform Scene {
    mat4 uSceneInverse;  // clip space of the camera -> camera-relative world
    vec4 uTarget;        // xy: size in pixels of the target being drawn, z: 1 when depth is 0 at the far plane, 2 when it is a distance, w: 1 when clip depth runs 0..1
    vec4 uBoxLow;        // the effect's bounding box, camera-relative
    vec4 uBoxHigh;
    vec4 uFogAndTerrain; // rgb: colour of distant haze, w: 1 to stop at terrain
    vec4 uQuality;       // x: samples, y: noise octaves, z: seconds, w: 1 where a smaller image is smoothed when it is enlarged
};

#define uViewSize uTarget.xy
#define uBoxMin uBoxLow.xyz
#define uBoxMax uBoxHigh.xyz
#define uFogColor uFogAndTerrain.rgb
#define uSteps int(uQuality.x)
#define uOctaves int(uQuality.y)

const float INF = 1.0e9;

vec3 rayOrigin = vec3(0.0);
vec3 sunLight = vec3(0.0);
const bool cardLit = false;

vec3 unproject(vec3 ndc) {
    vec4 p = uSceneInverse * vec4(ndc, 1.0);
    return p.xyz / p.w;
}

vec3 viewRay(vec2 ndc) {
    return normalize(unproject(vec3(ndc, uTarget.w > 0.5 ? 0.5 : 0.0)));
}

vec2 boxSpan(vec3 dir) {
    vec3 inv = 1.0 / dir;
    vec3 a = uBoxMin * inv;
    vec3 b = uBoxMax * inv;
    vec3 lo = min(a, b);
    vec3 hi = max(a, b);
    return vec2(max(max(lo.x, lo.y), max(lo.z, 0.0)), min(min(hi.x, hi.y), hi.z));
}

float luminance(vec3 colour) {
    return dot(colour, vec3(0.2126, 0.7152, 0.0722));
}

vec3 hueShare(vec3 colour, float share) {
    return mix(vec3(luminance(colour)), colour, share);
}

vec3 skyLight(vec3 ambient, vec3 sun, float up) {
    sunLight = sun;
    return mix(ambient, uFogColor, 0.45);
}

vec4 lightCard(float direct, float sky) {
    return vec4(0.0);
}

vec3 lightOn(vec3 ambient, float sky, float sun, vec3 card) {
    return ambient * sky + sunLight * sun;
}

float cloudDistance(vec2 uv, vec2 ndc, vec3 dir, out vec4 cloud) {
    cloud = vec4(0.0);
    return INF;
}

void gather(inout vec4 front, vec3 colour, float transmittance, float t, float cloudAt) {}

vec4 underClouds(vec4 whole, vec4 front, float haze, vec4 cloud, vec3 position) {
    return vec4(mix(whole.rgb, uFogColor * whole.a, haze), whole.a);
}

float dither(vec2 pixel) {
    vec3 p = fract(vec3(pixel.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}
