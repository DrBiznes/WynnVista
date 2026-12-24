uniform sampler2D uSceneDepth;

/** Unit view ray of a pixel. The camera is the origin, so any point on the ray gives its direction. */
vec3 viewRay(vec2 ndc) {
    return normalize(unproject(vec3(ndc, uTarget.w > 0.5 ? 0.5 : 0.0)));
}

/** Blocks to the terrain on a pixel, INF for sky. */
float sceneDistance(vec2 uv, vec2 ndc) {
    if (uFog.w < 0.5) return INF;
    float depth = texelFetch(uSceneDepth, ivec2(uv * vec2(textureSize(uSceneDepth, 0))), 0).r;
    if (uTarget.z > 1.5) return depth <= 0.0 ? INF : depth;
    if (uTarget.z > 0.5 ? depth <= 0.0 : depth >= 0.9999998) return INF;
    return length(unproject(vec3(ndc, uTarget.w > 0.5 ? depth : depth * 2.0 - 1.0)));
}
