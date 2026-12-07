// Shared by every world effect: the view ray of a pixel and the distance to the nearest terrain along it,
// from the vanilla depth buffer and, when present, the LOD renderer's own depth buffer.

uniform sampler2D uSceneDepth;
uniform sampler2D uLodDepth;
uniform sampler3D uNoise;
uniform sampler2D uFogProbe;  // written by fog_probe.fsh: the fog measurement, then the sky's colour in SKY_BANDS bands of elevation, each with the effect's own brightness when it was seen; second row: its bright parts
uniform sampler2D uTerrainDepth;  // vanilla depth as it was before a cloud mod drew its clouds into it
uniform sampler2D uCloudDepth;    // depth of that cloud layer alone, the far value (uSceneDepthParams.x) where it wrote none
uniform sampler2D uCloudColor;    // the cloud layer alone: premultiplied colour, opacity in alpha

uniform mat4 uSceneInverse;   // vanilla NDC -> camera-relative world
uniform vec2 uSceneDepthParams;  // the vanilla depth: x: its value at the far plane, which is its clear value (0 with Minecraft's reversed depth, 1 otherwise), y: 1 when depth is NDC z directly, 0 when NDC z is 2 * depth - 1
uniform mat4 uLodInverse;     // LOD NDC -> camera-relative world
uniform vec3 uLodParams;      // x: 1 when a LOD depth is bound, y: its clear value, z: 1 when depth is NDC z directly
uniform vec3 uCloudParams;    // x: 1 when a cloud mod's layer is bound, 2 when a shader pack's clouds are (uCloudColor then holds r: distance in blocks, a: opacity), y: 1 when the image holds the layer's colour unchanged, z: its height above the camera
uniform vec2 uViewSize;     // size of the target being drawn, which may be smaller than the depth textures
uniform vec3 uBoxMin;         // the effect's bounding box, camera-relative
uniform vec3 uBoxMax;
uniform vec3 uFogColor;
uniform sampler2D uFogTable;  // a pack's or LOD mod's fog (FogTable): x over ground distance, y over height; r: haze, g: fade
uniform vec4 uFogTableRange;  // x: 1 / ground distance covered, 0 without a table, y: lowest height, camera-relative, z: 1 / height covered, w: 1 when the probe's measurement still applies
uniform vec4 uFogTableColor;  // rgb: the fog's colour, a: 1 when it is known, 0 to take it from the probe
uniform mat4 uSceneForward;   // camera-relative world -> vanilla clip space
uniform vec4 uBiomeFog;       // WynnIris' fog over a shader pack's finished image (BiomeFog): x: blocks in front of the camera at which it begins, y: 1 / the blocks over which it grows, z: its full strength, 0 without it, w: blocks past which nothing is in the vanilla depth and it is full
uniform vec3 uBiomeFogColor;
uniform float uSkyMatch;      // 1 while a shader pack renders and the effect is lit by the sky that pack drew
uniform float uReference;     // brightness of a middling part of the effect under its own light, now
uniform sampler2D uOpaqueDepth;   // vanilla depth as it was before translucents were drawn (a shader pack's depthtex1)
uniform sampler2D uLodSurface;    // the LOD renderer's depth with its water
uniform sampler2D uLodOpaque;     // and without it; the same texture as uLodSurface when the two are not kept apart
uniform vec2 uMirror;         // x: 1 while an effect's reflection in water is drawn instead of the effect, y: seconds, for the ripples
uniform vec3 uMirrorCamera;   // the camera's place in the ripple pattern, which repeats
uniform vec3 uWater;          // how much the pack's water reflects: x: seen from straight above, y: exponent of the rise towards a grazing view, z: strength
uniform sampler2D uSceneResolved;  // a shader pack's distance to the scene, resolved over frames as its image is (see sceneEdge)
uniform float uEdges;         // 1 while that is bound and this pass steadies the effect along terrain edges with it
uniform float uEdgePower;     // the power the near surface's share of an edge pixel is raised to: below 1 to favour the near surface (see sceneEdge)
uniform sampler2D uLowDistance;    // the distance each march of the half-resolution path went to (see halfCovers)
uniform float uFixup;         // 1 while an effect is marched at full size on the pixels its half-resolution marches do not cover, 2 when the stencil already leaves only those
uniform sampler2D uLightCard;      // a shader pack's light card: what its light makes of a white, matt surface in its finished image (see lightCard)
uniform float uLightCardOn;   // 1 while that is bound
uniform sampler2D uBehind;    // the world image as it was before this effect was drawn, while uEdges is 1 (see edgeOnImage)
uniform int uSteps;           // ray-march samples, already reduced for small or distant effects
uniform int uOctaves;         // noise octaves worth sampling at this distance

const float INF = 1.0e9;
const int SKY_BANDS = 8;      // EffectFog.SKY_BANDS: equal steps of the sine of the elevation, horizon first

/**
 * Where this pixel's ray starts, camera-relative: the camera, or for a reflection the point behind the water
 * that the reflected ray seems to come from, so that distances along the ray are the whole path to the eye.
 */
vec3 rayOrigin = vec3(0.0);
/** Distance along the ray before which nothing is drawn: the way to the water, for a reflection. */
float rayStart = 0.0;
/** Share of what the ray gathers that reaches the eye: the water's reflectance, for a reflection. */
float rayWeight = 1.0;

vec3 unproject(mat4 toWorld, vec3 ndc) {
    vec4 p = toWorld * vec4(ndc, 1.0);
    return p.xyz / p.w;
}

/** NDC z of a vanilla depth value. */
float sceneNdc(float depth) {
    return uSceneDepthParams.y > 0.5 ? depth : depth * 2.0 - 1.0;
}

/** Whether a vanilla depth value is something drawn rather than the cleared sky. */
bool sceneHit(float depth) {
    return abs(depth - uSceneDepthParams.x) > 2.0e-7;
}

/** Whether vanilla depth `a` is nearer the camera than `b` by more than `margin`. */
bool sceneNearer(float a, float b, float margin) {
    return uSceneDepthParams.x > 0.5 ? a < b - margin : a > b + margin;
}

/** Unit view ray of this pixel in camera-relative world space; the camera is the origin. */
vec3 viewRay(vec2 ndc) {
    return normalize(unproject(uSceneInverse, vec3(ndc, sceneNdc(uSceneDepthParams.x)))
            - unproject(uSceneInverse, vec3(ndc, sceneNdc(1.0 - uSceneDepthParams.x))));
}

/** Where the ray from rayOrigin is inside the effect's bounding box; empty (x >= y) when it misses. */
vec2 boxSpan(vec3 dir) {
    vec3 inv = 1.0 / dir;
    vec3 a = (uBoxMin - rayOrigin) * inv;
    vec3 b = (uBoxMax - rayOrigin) * inv;
    vec3 lo = min(a, b);
    vec3 hi = max(a, b);
    return vec2(max(max(lo.x, lo.y), max(lo.z, rayStart)), min(min(hi.x, hi.y), hi.z));
}

/**
 * While not negative, the distance sceneDistance() returns in place of what the depth buffers hold on the
 * pixel: effect_main.glsl marches an edge pixel once for each of the two surfaces that share it.
 */
float sceneOverride = -1.0;

/** Distance along a pixel's ray to the nearest terrain the depth buffers hold on it, INF for sky. */
float depthDistance(vec2 uv, vec2 ndc) {
    float nearest = INF;
    float depth = texelFetch(uSceneDepth, ivec2(uv * vec2(textureSize(uSceneDepth, 0))), 0).r;
    if (uCloudParams.x > 0.5 && uCloudParams.x < 1.5) {
        // Where the vanilla depth is a cloud's, the terrain behind it is in the copy made before the clouds.
        ivec2 texel = ivec2(uv * vec2(textureSize(uCloudDepth, 0)));
        if (!sceneNearer(depth, texelFetch(uCloudDepth, texel, 0).r, 1.0e-6)) depth = texelFetch(uTerrainDepth, texel, 0).r;
    }
    // Sky, and LOD depth that Voxy clamps onto the vanilla far plane, are not real vanilla hits.
    if (sceneHit(depth)) {
        nearest = length(unproject(uSceneInverse, vec3(ndc, sceneNdc(depth))));
    }
    if (uLodParams.x > 0.5) {
        float lod = texelFetch(uLodDepth, ivec2(uv * vec2(textureSize(uLodDepth, 0))), 0).r;
        // Voxy leaves its near plane on every pixel the vanilla world covers, to keep its LODs off them:
        // that is no terrain 16 blocks away.
        if (lod != uLodParams.y && lod != 1.0 - uLodParams.y) {
            float z = uLodParams.z > 0.5 ? lod : lod * 2.0 - 1.0;
            nearest = min(nearest, length(unproject(uLodInverse, vec3(ndc, z))));
        }
    }
    return nearest;
}

/** Distance along this pixel's ray at which the terrain ends an effect. */
float sceneDistance(vec2 uv, vec2 ndc) {
    return sceneOverride >= 0.0 ? sceneOverride : depthDistance(uv, ndc);
}

const float EDGE_RANGE = 16.0;      // log2 of the furthest distance a pack's resolved distance holds
const float EDGE_SAME = 0.004;      // distances within this many doublings of each other are one surface: 0.3%
const float EDGE_APART = 0.012;     // and only surfaces at least this many apart make an edge worth two marches

/** A distance as the pack stores it: log2(1 + blocks) / EDGE_RANGE, sky 1. */
float resolvedCode(float blocks) {
    return log2(1.0 + min(blocks, 65535.0)) / EDGE_RANGE;
}

/** The distance a pack's stored value stands for, INF for sky. */
float resolvedBlocks(float code) {
    return code > 0.99998 ? INF : exp2(code * EDGE_RANGE) - 1.0;
}

/** Set by sceneEdge(): which of the eight pixels around an edge pixel (bit 3 * row + column) are its far surface, and which its near one. */
int edgeFar = 0;
int edgeNear = 0;

vec3 imageToLight(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }
vec3 lightToImage(vec3 c) { return pow(max(c, vec3(0.0)), vec3(1.0 / 2.2)); }

/** The mean of the world image as it was before this effect over the pixels around `pixel` in `mask`, and their count in w. */
vec4 behindAround(ivec2 pixel, int mask) {
    ivec2 size = textureSize(uBehind, 0);
    vec4 sum = vec4(0.0);
    for (int i = 0; i < 9; i++) {
        if ((mask & (1 << i)) == 0) continue;
        sum += vec4(texelFetch(uBehind, clamp(pixel + ivec2(i % 3 - 1, i / 3 - 1), ivec2(0), size - 1), 0).rgb, 1.0);
    }
    return sum.w > 0.5 ? vec4(sum.rgb / sum.w, sum.w) : sum;
}

/**
 * The near surface's share of an edge pixel as the image shows it: how far the pixel's colour lies from that
 * of its far neighbours towards that of its near ones, in light. Where the two surfaces' colours are too close
 * to tell, `share`, the share by the pack's resolved distance, is kept.
 */
float imageShare(vec2 uv, float share) {
    ivec2 pixel = ivec2(uv * vec2(textureSize(uBehind, 0)));
    vec4 behind = behindAround(pixel, edgeFar);
    vec4 front = behindAround(pixel, edgeNear);
    if (behind.w < 0.5 || front.w < 0.5) return share;
    vec3 behindLight = imageToLight(behind.rgb);
    vec3 apart = imageToLight(front.rgb) - behindLight;
    float contrast = dot(apart, apart);
    vec3 hereLight = imageToLight(texelFetch(uBehind, pixel, 0).rgb);
    float measured = clamp(dot(hereLight - behindLight, apart) / max(contrast, 1.0e-8), 0.0, 1.0);
    return mix(share, measured, smoothstep(1.0e-4, 1.0e-3, contrast));
}

/**
 * Whether two surfaces share this pixel. If so, their distances and the share of the pixel that the near one
 * covers; if not, the distance to the one surface in `near`.
 *
 * A shader pack with temporal anti-aliasing shifts the scene by part of a pixel each frame and blends the
 * frames into a still image. The depth buffer is that of one shifted frame, so along the edge of a block a
 * pixel is the block in one frame and what is behind it in the next, and an effect cut off by the depth is
 * there and gone by turns over an image that does not move. A pack that also resolves its scene's distance
 * the way it resolves its colour (uSceneResolved; Wynn-Photon does) tells which surfaces the pixel holds: its
 * value lies between the nearest and the furthest distance among this pixel and the eight around it, by the
 * share of each. The effect is then marched for both and mixed by the share, the same in every frame.
 *
 * The share itself is read from the image where the two surfaces' colours differ (imageShare): the pack
 * resolves its colour and its distance with different weights and clamps, and smooths its colour along edges
 * again afterwards, so the distance's share was often half again the colour's, and on every other pixel of an
 * outline the distance had settled on the block while the colour was still part sky. A pixel beside an edge
 * is therefore an edge pixel whatever its own distance says, and is marched once more only when its colour
 * shows both surfaces.
 *
 * On a pixel that is all one surface the pack's value is that surface's distance without the frame's shift,
 * and is returned in place of the depth's: where a wall seen at a slant passes through something an effect
 * draws, the depth of one frame put the wall in front of it and that of the next behind it.
 *
 * The pack's value is only used where it lies between the nearest and furthest of the nine, which a buffer
 * the pack did not write this frame would not; elsewhere the pixel is as the depth has it.
 */
bool sceneEdge(vec2 uv, vec2 ndc, out float near, out float far, out float nearShare) {
    float here = depthDistance(uv, ndc);
    near = here;
    far = here;
    nearShare = 1.0;
    float resolved = texelFetch(uSceneResolved, ivec2(uv * vec2(textureSize(uSceneResolved, 0))), 0).r;
    float same = EDGE_SAME / EDGE_RANGE;
    bool settled = abs(resolved - resolvedCode(here)) < same;
    vec2 pixel = 1.0 / uViewSize;
    // A settled pixel whose eight neighbours the pack has at about its own distance is inside a surface, which
    // its resolved distance alone tells without the depth of the eight.
    if (settled) {
        ivec2 texel = ivec2(uv * vec2(textureSize(uSceneResolved, 0)));
        ivec2 last = textureSize(uSceneResolved, 0) - 1;
        bool inside = true;
        for (int i = 0; i < 9 && inside; i++) {
            if (i == 4) continue;
            float other = texelFetch(uSceneResolved, clamp(texel + ivec2(i % 3 - 1, i / 3 - 1), ivec2(0), last), 0).r;
            inside = abs(other - resolved) < EDGE_APART / EDGE_RANGE;
        }
        if (inside) {
            near = resolvedBlocks(resolved);
            return false;
        }
    }
    float around[9];
    for (int i = 0; i < 9; i++) {
        if (i == 4) {
            around[i] = here;
            continue;
        }
        vec2 offset = vec2(float(i % 3) - 1.0, float(i / 3) - 1.0) * pixel;
        float d = depthDistance(clamp(uv + offset, 0.5 * pixel, 1.0 - 0.5 * pixel), ndc + 2.0 * offset);
        around[i] = d;
        near = min(near, d);
        far = max(far, d);
    }
    float nearCode = resolvedCode(near);
    float farCode = resolvedCode(far);
    if (resolved < nearCode - same || resolved > farCode + same) {
        near = here;
        return false;
    }
    if (farCode - nearCode < EDGE_APART / EDGE_RANGE) {
        near = resolvedBlocks(resolved);
        return false;
    }
    edgeFar = 0;
    edgeNear = 0;
    for (int i = 0; i < 9; i++) {
        if (i == 4) continue;
        float code = resolvedCode(around[i]);
        if (code > farCode - same) edgeFar |= 1 << i;
        if (code < nearCode + same) edgeNear |= 1 << i;
    }
    float share = clamp((farCode - resolved) / (farCode - nearCode), 0.0, 1.0);
    // A settled pixel's own surface is where the pack has it.
    if (settled) {
        if (share > 0.5) near = resolvedBlocks(resolved);
        else far = resolvedBlocks(resolved);
    }
    share = imageShare(uv, share);
    // A light effect behind thin plants favours them (uEdgePower below 1): a vine or hanging grass, all holes
    // and strands a pixel wide, has a share of about a half on every pixel whenever the pack's distance is not
    // settled on single strands, while the camera moves and for a second after, and the light effect laid over
    // the far half made it a pale ghost of itself. The light rim that the share was once squared against is
    // gone since the pixel is taken apart (edgeOnImage), so every other effect takes the share as it is.
    nearShare = pow(share, uEdgePower);
    if (nearShare > 0.998) return false;
    if (nearShare < 0.002) {
        near = far;
        return false;
    }
    return true;
}

/** Whether one of the sixteen half-resolution marches around `uv` went to terrain about `here` blocks away. */
bool lowMatches(vec2 uv, float here) {
    ivec2 size = textureSize(uLowDistance, 0);
    ivec2 base = ivec2(floor(uv * vec2(size) - 0.5));
    float same = 0.08 * here + 1.0;
    for (int i = 0; i < 16; i++) {
        ivec2 texel = base + ivec2(i & 3, i >> 2) - 1;
        if (texel.x < 0 || texel.y < 0 || texel.x >= size.x || texel.y >= size.y) continue;
        if (abs(min(texelFetch(uLowDistance, texel, 0).r, 1.0e5) - here) <= same) return true;
    }
    return false;
}

/**
 * Whether the half-resolution marches around this pixel hold what it needs: one that went as far as its
 * terrain, or along an edge a shader pack resolves over frames, one for each of the two surfaces on it. A bar
 * of a fence, a vine or a twig a pixel or two wide is often met by none of them, since they are two pixels
 * apart: such a pixel is left out when the marches are put on the image (upsample.fsh) and marched by itself
 * at full size afterwards (effect_main.glsl, uFixup). Given a neighbour's march instead, it had the mist of
 * the gap beside it in one frame and none in the next under a pack that shifts the scene every frame.
 */
bool halfCovers(vec2 uv, vec2 ndc) {
    float near;
    float far;
    float nearShare;
    if (uEdges < 0.5) return lowMatches(uv, min(depthDistance(uv, ndc), 1.0e5));
    if (sceneEdge(uv, ndc, near, far, nearShare)) {
        return lowMatches(uv, min(far, 1.0e5)) && lowMatches(uv, min(near, 1.0e5));
    }
    return lowMatches(uv, min(near, 1.0e5));
}

/**
 * The finished colour of an edge pixel that sceneEdge() found, from the effect over its near surface
 * (`nearSeen`) and over its far one (`farSeen`), both premultiplied, and the near one's share of the pixel.
 *
 * The world image on such a pixel is the pack's blend of the near surface with what it drew behind it: its
 * sky, where an effect is the first thing there. The effect belongs in front of only the far part. Laid over
 * the whole blend by the far share, the sky stayed in by the near share: a light rim around every block in
 * front of a dark effect, which the void under the Sky Islands showed along every island. The pixel is taken
 * apart instead. What the pack drew behind is the image on the neighbours that are the far surface (uBehind
 * holds the image as it was before this effect), the near surface is what is left once that much of it is
 * taken out, and each is put under its own result and the two mixed again, in light, as the pack blends.
 * Where neither result holds anything, the pixel comes out as the image had it, whatever the share.
 */
vec4 edgeOnImage(vec2 uv, vec4 nearSeen, vec4 farSeen, float share) {
    ivec2 pixel = ivec2(uv * vec2(textureSize(uBehind, 0)));
    vec4 behind = behindAround(pixel, edgeFar);
    if (behind.w < 0.5) return mix(farSeen, nearSeen, share);
    vec3 behindLight = imageToLight(behind.rgb);
    vec3 hereLight = imageToLight(texelFetch(uBehind, pixel, 0).rgb);
    vec3 nearLight = max(hereLight - (1.0 - share) * behindLight, vec3(0.0)) / max(share, 1.0e-3);
    vec3 nearColour = nearSeen.rgb + lightToImage(nearLight) * (1.0 - nearSeen.a);
    vec3 farColour = farSeen.rgb + behind.rgb * (1.0 - farSeen.a);
    return vec4(lightToImage(mix(imageToLight(farColour), imageToLight(nearColour), share)), 1.0);
}

/**
 * Puts an effect's premultiplied colour behind the fog already in the world image: as terrain at the
 * effect's distance loses its detail to fog, the effect takes on that terrain's colour. While a fog model
 * replaces the measurement the probe's visibility is 1 and this changes nothing.
 */
vec3 throughFog(vec3 colour, float alpha) {
    vec4 fog = texelFetch(uFogProbe, ivec2(0), 0);
    return mix(fog.rgb * alpha, colour, fog.a);
}

/**
 * The modelled fog between the camera and a camera-relative position: x is the share of an effect there that
 * takes the fog's colour, y the share that fades into what is behind it. Zero without a table.
 */
vec2 tableFog(vec3 position) {
    vec2 uv = vec2(length(position.xz) * uFogTableRange.x, (position.y - uFogTableRange.y) * uFogTableRange.z);
    vec2 edge = 0.5 / vec2(textureSize(uFogTable, 0));
    return textureLod(uFogTable, clamp(uv, edge, 1.0 - edge), 0.0).rg;
}

const float BIOME_FOG_REACH_FROM = 0.8;  // BiomeFog.REACH_FROM

/**
 * Share of something at a camera-relative position that WynnIris' biome fog replaces with its colour. That
 * pass fogs the finished image by each pixel's vanilla depth before the effects are drawn, and in full where
 * there is none: the sky, and LOD terrain with it. Something out there is fogged as they are.
 */
float biomeFog(vec3 position) {
    if (uBiomeFog.z <= 0.0) return 0.0;
    float depth = (uSceneForward * vec4(position, 1.0)).w;
    float ramp = clamp((depth - uBiomeFog.x) * uBiomeFog.y, 0.0, 1.0);
    return max(ramp, smoothstep(BIOME_FOG_REACH_FROM, 1.0, depth / uBiomeFog.w)) * uBiomeFog.z;
}

int skyBands[SKY_BANDS];
bool skyRead = false;

/**
 * The sky as the probe saw it at an elevation given by its sine: its average colour, or with `bright` the
 * colour of its bright parts. Below the horizon it is the horizon's. A band with no sky in view has the
 * colour of the nearest band that has. Negative while no sky has been seen at all. In a: the effect's own
 * brightness when that sky was seen.
 */
vec4 skyAt(float up, bool bright) {
    if (!skyRead) {
        skyRead = true;
        bool seen[SKY_BANDS];
        for (int i = 0; i < SKY_BANDS; i++) seen[i] = texelFetch(uFogProbe, ivec2(1 + i, 0), 0).r >= 0.0;
        for (int i = 0; i < SKY_BANDS; i++) {
            skyBands[i] = i;
            for (int k = 0; k < SKY_BANDS; k++) {
                if (i - k >= 0 && seen[i - k]) { skyBands[i] = i - k; break; }
                if (i + k < SKY_BANDS && seen[i + k]) { skyBands[i] = i + k; break; }
            }
        }
    }
    float band = clamp(up * float(SKY_BANDS) - 0.5, 0.0, float(SKY_BANDS - 1));
    int below = min(int(band), SKY_BANDS - 2);
    int row = bright ? 1 : 0;
    return mix(texelFetch(uFogProbe, ivec2(1 + skyBands[below], row), 0),
            texelFetch(uFogProbe, ivec2(1 + skyBands[below + 1], row), 0), band - float(below));
}

/**
 * Share of an effect at distance `t` along the ray that is in front of the cloud at `cloudAt`. A cloud mod's
 * layer has a surface. A shader pack's distance is somewhere inside a cloud it marched through, so there the
 * effect passes behind it gradually.
 */
float beforeCloud(float t, float cloudAt) {
    return uCloudParams.x > 1.5 ? 1.0 - smoothstep(0.8, 1.25, t / cloudAt) : step(t, cloudAt);
}

vec4 gatheredBefore = vec4(0.0);
float shareBefore = 1.0;

/** Forgets what a march has gathered, before the pixel is marched a second time. */
void resetMarch() {
    gatheredBefore = vec4(0.0);
    shareBefore = 1.0;
}

/**
 * Keeps `front`, the part of a march that is in front of the clouds, up to date. Called with what the march
 * has gathered so far each time it is about to add something at distance `t`, and once more when it is done.
 */
void gather(inout vec4 front, vec3 colour, float transmittance, float t, float cloudAt) {
    vec4 gathered = vec4(colour, 1.0 - transmittance);
    front += (gathered - gatheredBefore) * shareBefore;
    gatheredBefore = gathered;
    shareBefore = beforeCloud(t, cloudAt);
}

/**
 * Distance along this pixel's ray to the cloud layer, INF where it has no cloud, and the cloud itself:
 * premultiplied colour, opacity in alpha.
 */
float cloudDistance(vec2 uv, vec2 ndc, vec3 dir, out vec4 cloud) {
    cloud = vec4(0.0);
    // A reflection is drawn without the clouds mirrored in front of it.
    if (uCloudParams.x < 0.5 || uMirror.x > 0.5) return INF;
    ivec2 texel = ivec2(uv * vec2(textureSize(uCloudColor, 0)));
    cloud = texelFetch(uCloudColor, texel, 0);
    if (uCloudParams.x > 1.5) {
        // A shader pack's clouds: only where they are and how much they hide is known, not their colour.
        float reach = cloud.r;
        cloud = vec4(0.0, 0.0, 0.0, cloud.a);
        return cloud.a <= 0.0 ? INF : reach;
    }
    if (cloud.a <= 0.0) return INF;
    float depth = texelFetch(uCloudDepth, texel, 0).r;
    if (sceneHit(depth)) return length(unproject(uSceneInverse, vec3(ndc, sceneNdc(depth))));
    // Clouds past the far plane have no depth of their own: they are where the ray meets the layer's height.
    float t = uCloudParams.z / dir.y;
    return t > 0.0 ? t : length(unproject(uSceneInverse, vec3(ndc, sceneNdc(uSceneDepthParams.x))));
}

/**
 * The finished pixel of an effect: `whole` is the march's premultiplied colour and opacity, `front` the same
 * for the part of it nearer than the clouds, each of the march's samples weighted by beforeCloud(). Both get the haze and fog, then the cloud goes between them, so
 * the part behind is seen through the cloud. `position` is where the effect begins on this pixel's ray, and
 * `haze` the effect's own guess at the haze there, used when no pack's or LOD mod's fog is modelled. Of a
 * reflection, only what the water reflects is returned.
 */
vec4 underClouds(vec4 whole, vec4 front, float haze, vec4 cloud, vec3 position) {
    vec3 hazeColour = uFogColor;
    if (uFogTableRange.x > 0.0) {
        vec2 fog = tableFog(position);
        // Towards the LOD border the effect thins out into the sky behind it, as the terrain does.
        whole *= 1.0 - fog.y;
        front *= 1.0 - fog.y;
        if (uFogTableRange.w < 0.5) {
            haze = fog.x;
            // Fog in front of an effect has the colour of the sky in its direction: at the horizon what
            // distant terrain fades into, higher up what the pack drew there. Nothing yet if none was seen.
            vec3 seen = skyAt(position.y / max(length(position), 1.0e-3), false).rgb;
            hazeColour = uFogTableColor.a > 0.5 ? uFogTableColor.rgb : (seen.r < 0.0 ? uFogColor : seen);
        }
    }
    whole.rgb = throughFog(mix(whole.rgb, hazeColour * whole.a, haze), whole.a);
    front.rgb = throughFog(mix(front.rgb, hazeColour * front.a, haze), front.a);
    // WynnIris' fog is the last thing over the world, so it goes over the effect last, as it would have had
    // the effect been in the image. In full fog the effect is then the colour of the fogged sky behind it.
    // A reflection is part of its water, which that pass has fogged already: see mirror().
    if (uMirror.x < 0.5) {
        float mist = biomeFog(position);
        // All fog: the fogged sky that is there already, left as it is (BiomeFog.WHOLE).
        if (mist >= 0.999) return vec4(0.0);
        whole.rgb = mix(whole.rgb, uBiomeFogColor * whole.a, mist);
        front.rgb = mix(front.rgb, uBiomeFogColor * front.a, mist);
    }
    vec3 colour = front.rgb + (whole.rgb - front.rgb) * (1.0 - cloud.a);
    float behind = whole.a - front.a;
    // Blending the effect over the image also covers the cloud that is in front of it. With the cloud's
    // colour known that share is put back exactly; otherwise the effect covers less where the cloud is.
    vec4 seen = uCloudParams.y > 0.5 ? vec4(colour + behind * cloud.rgb, whole.a)
            : vec4(colour, front.a + behind * (1.0 - cloud.a));
    return seen * rayWeight;
}

const float SKY_SHARE = 1.2;   // of the brightness of a pack's sky that an effect's sky light has
const float SUN_SHARE = 0.75;  // and of the brightness of that sky's bright parts that its sun or moon light has
const float SKY_HUE = 0.8;     // share of the pack's sky hue taken on by the effect's sky light
// The sun, the moon and the stars are in the sky too: its bright parts count for no more than this many
// times its average.
const float BRIGHTEST = 2.0;

/** Set by skyLight(): the sun or moon light on the effect. */
vec3 sunLight = vec3(0.0);
/** Set by skyLight(): whether a pack's light card lights the effect in place of that (see lightOn). */
bool cardLit = false;

float luminance(vec3 colour) {
    return dot(colour, vec3(0.2126, 0.7152, 0.0722));
}

const vec2 CARD_SIZE = vec2(32.0, 16.0);    // texels of a light card
const float CARD_RANGE = 2.0;               // the most of either light it holds

/**
 * A shader pack's light card: the colour a white, matt surface has in the pack's finished image when it gets
 * `direct` of the pack's sun or moon light (1: facing it, unshadowed) and `sky` of its sky light (1: under
 * the open sky). The pack has put its own exposure, tone mapping and grading into it, so the result is a
 * colour of the image the effects are drawn over. Alpha 0 when there is no card, or the pack has not written
 * it: the effect then lights itself from the sky the probe saw.
 */
vec4 lightCard(float direct, float sky) {
    if (uLightCardOn < 0.5) return vec4(0.0);
    vec2 at = clamp(vec2(direct, sky) / CARD_RANGE, 0.0, 1.0) * (CARD_SIZE - 1.0);
    ivec2 low = min(ivec2(at), ivec2(CARD_SIZE) - 2);
    vec2 part = at - vec2(low);
    vec4 card = mix(mix(texelFetch(uLightCard, low, 0), texelFetch(uLightCard, low + ivec2(1, 0), 0), part.x),
            mix(texelFetch(uLightCard, low + ivec2(0, 1), 0), texelFetch(uLightCard, low + ivec2(1, 1), 0), part.x),
            part.y);
    return card.a < 0.99 ? vec4(0.0) : card;
}

/**
 * `colour` at its own brightness with `share` of its hue. An effect takes only a part of the hue of a light
 * card's light: with all of it, it has the colour of the pack's haze and is lost in it.
 */
vec3 hueShare(vec3 colour, float share) {
    return mix(vec3(luminance(colour)), colour, share);
}

/**
 * The light on a part of an effect seen at an elevation whose sine is `up`: returns its sky light and sets
 * sunLight, given the `ambient` and `sun` of the effect's own model. Without a shader pack those are used,
 * the sky light tinted by the game's fog colour. Under one, the pack has drawn, exposed and graded a sky the
 * game knows nothing about, and the effect is lit by that sky as it is behind it: the sky light has its
 * colour and brightness there, and the sun or moon light the brightness of its bright parts. Where clouds
 * stand out from the sky their lit sides also show the colour of the pack's sun or moon; an even sky does
 * not, and there the model's own sun keeps its colour. A sky that has gone out of view was seen at another
 * time of day: its brightness is scaled by how much the effect's own has changed since, so the effect goes
 * on following the time of day.
 */
vec3 skyLight(vec3 ambient, vec3 sun, float up) {
    sunLight = sun;
    cardLit = lightCard(0.0, 0.0).a > 0.5;
    // The card takes the place of the sky the probe saw: lightOn() uses neither of the two lights.
    if (cardLit) return ambient;
    if (uSkyMatch < 0.5) return mix(ambient, uFogColor, 0.45);
    vec4 sky = skyAt(up, false);
    if (sky.r < 0.0) return ambient;
    vec3 bright = max(skyAt(up, true).rgb, 0.0);
    float follow = uReference / max(sky.a, 1.0e-3);
    float seen = max(luminance(sky.rgb), 1.0e-3);
    float most = clamp(luminance(bright), seen, BRIGHTEST * seen) * follow;
    float clouds = smoothstep(1.1, 1.4, most / seen);
    vec3 hue = mix(sun / max(luminance(sun), 1.0e-3), bright / max(luminance(bright), 1.0e-3), clouds);
    sunLight = SUN_SHARE * most * hue;
    return SKY_SHARE * seen * follow * mix(ambient / max(luminance(ambient), 1.0e-3), sky.rgb / seen, SKY_HUE);
}

/**
 * The light on a part of an effect that takes `sky` of its sky light and `sun` of its sun or moon light,
 * before its own colour; call skyLight() first, which returns the `ambient`. Under a pack with a light card
 * it is what that pack's light makes of a white, matt surface, exposed and graded as the rest of its image:
 * `card` holds how much of the pack's sun or moon light (x) and of its sky light (y) a full share is, and the
 * share of that light's hue the effect takes on (z). Otherwise it is the sky light and sunLight of skyLight().
 */
vec3 lightOn(vec3 ambient, float sky, float sun, vec3 card) {
    if (cardLit) return hueShare(lightCard(card.x * sun, card.y * sky).rgb, card.z);
    return ambient * sky + sunLight * sun;
}

const float NOISE_SIZE = 32.0;

float noise(vec3 p) {
    p *= NOISE_SIZE;
    vec3 cell = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return textureLod(uNoise, (cell + f + 0.5) / NOISE_SIZE, 0.0).r;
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

/** Per-pixel offset of the first sample; white noise hides step banding without a visible pattern. */
float dither(vec2 pixel) {
    vec3 p = fract(vec3(pixel.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

const float RIPPLE = 0.03;          // how far ripples tilt the water's surface
const float RIPPLE_SIZE = 6.0;      // blocks from one ripple to the next
const int TRACE_STEPS = 16;         // samples of the scene along a reflected ray

/**
 * The nearest surface on this pixel, camera-relative, and whether it is translucent with something else
 * behind it, as water is: its depth differs from the depth drawn without translucents.
 */
bool translucentSurface(vec2 uv, vec2 ndc, out vec3 point) {
    point = vec3(0.0);
    float nearest = INF;
    bool translucent = false;
    if (uLodParams.x > 0.5) {
        ivec2 texel = ivec2(uv * vec2(textureSize(uLodSurface, 0)));
        float surface = texelFetch(uLodSurface, texel, 0).r;
        if (surface != uLodParams.y && surface != 1.0 - uLodParams.y) {
            point = unproject(uLodInverse, vec3(ndc, uLodParams.z > 0.5 ? surface : surface * 2.0 - 1.0));
            nearest = length(point);
            translucent = texelFetch(uLodOpaque, texel, 0).r != surface;
        }
    }
    float depth = texelFetch(uSceneDepth, ivec2(uv * vec2(textureSize(uSceneDepth, 0))), 0).r;
    if (sceneHit(depth)) {
        vec3 hit = unproject(uSceneInverse, vec3(ndc, sceneNdc(depth)));
        // Voxy also writes its LODs into the vanilla depth, after the copy without translucents was taken.
        // Only a hit clearly nearer than the LOD is the vanilla world's.
        if (length(hit) < nearest * 0.98 - 0.5) {
            point = hit;
            translucent = sceneNearer(depth, texelFetch(uOpaqueDepth, ivec2(uv * vec2(textureSize(uOpaqueDepth, 0))), 0).r, 0.0);
        }
    }
    return translucent;
}

/**
 * Turns this pixel's ray into its reflection in the water on this pixel: sets rayOrigin, rayStart and
 * rayWeight and replaces dir. Returns how far along the new ray it is clear of terrain, 0 where the pixel is
 * not level water seen from above or the reflected ray misses the effect.
 */
float mirror(vec2 uv, vec2 ndc, inout vec3 dir) {
    vec3 point;
    bool water = translucentSurface(uv, ndc, point);
    // Taken before any branch on the pixel: derivatives are undefined after one.
    vec3 across = dFdx(point);
    vec3 along = dFdy(point);
    if (!water || dir.y > -0.003) return 0.0;
    // Glass walls, portals and the like are translucent too; only a level surface is taken for water.
    vec3 facing = cross(across, along);
    if (abs(facing.y) < 0.9 * length(facing)) return 0.0;

    // Ripples tilt the surface a little. They are dropped where a pixel spans more water than one covers.
    float reach = length(point);
    vec3 at = vec3((point.xz + uMirrorCamera.xz) / RIPPLE_SIZE, uMirror.y * 0.5) / NOISE_SIZE;
    vec2 tilt = vec2(noise(at), noise(at + vec3(0.37, 0.61, 0.5))) - 0.5;
    tilt *= RIPPLE * (1.0 - smoothstep(0.2, 0.8, max(length(across), length(along)) / RIPPLE_SIZE));
    vec3 normal = normalize(vec3(tilt.x, 1.0, tilt.y));
    vec3 reflected = reflect(dir, normal);
    if (reflected.y <= 0.0) reflected = vec3(dir.x, -dir.y, dir.z);

    rayOrigin = point - reflected * reach;
    rayStart = reach;
    rayWeight = uWater.z * (uWater.x + (1.0 - uWater.x) * pow(1.0 - clamp(dot(-dir, normal), 0.0, 1.0), uWater.y));
    // What WynnIris' biome fog has left of the water is all a reflection in it can add to.
    rayWeight *= 1.0 - biomeFog(point);
    dir = reflected;
    vec2 span = boxSpan(dir);
    if (span.y <= span.x) return 0.0;

    // Terrain between the water and the effect hides the reflection. The reflected ray is followed across
    // the image, in steps that grow with distance, until it passes just behind something the image holds.
    // A sample outside the image tells nothing and is taken as clear.
    float extent = span.y - reach;
    float jitter = dither(gl_FragCoord.xy + 11.0);
    float previous = 0.0;
    for (int i = 0; i < TRACE_STEPS; i++) {
        float f = (float(i) + jitter) / float(TRACE_STEPS);
        float s = extent * f * f;
        vec3 q = point + dir * s;
        vec4 clip = uSceneForward * vec4(q, 1.0);
        vec2 spot = clip.xy / max(clip.w, 1.0e-4);
        if (clip.w > 0.05 && abs(spot.x) < 1.0 && abs(spot.y) < 1.0) {
            float seen = sceneDistance(spot * 0.5 + 0.5, spot);
            float behind = length(q) - seen;
            // Something far in front of the ray's point, as seen from the camera, is not in the ray's way.
            if (behind > 1.0 + 0.003 * seen && behind < (s - previous) * 1.5 + 4.0) return reach + previous;
        }
        previous = s;
    }
    return span.y;
}

/**
 * Starts this pixel's ray: its direction, and how far along it the scene lets an effect be drawn. That is
 * the view ray up to the nearest terrain or, while reflections are drawn, its reflection in water.
 */
float beginRay(vec2 uv, vec2 ndc, out vec3 dir) {
    dir = viewRay(ndc);
    if (uMirror.x < 0.5) return sceneDistance(uv, ndc);
    return mirror(uv, ndc, dir);
}
