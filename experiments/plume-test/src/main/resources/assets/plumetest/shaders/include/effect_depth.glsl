uniform sampler2D uSceneDepth;

/** Blocks to the terrain on a pixel, INF for sky. */
float sceneDistance(vec2 uv, vec2 ndc) {
    float depth = texelFetch(uSceneDepth, ivec2(uv * vec2(textureSize(uSceneDepth, 0))), 0).r;
    if (uFogAndTerrain.w < 0.5 || (uTarget.z > 0.5 ? depth <= 0.0 : depth >= 0.9999998)) return INF;
    return length(unproject(vec3(ndc, uTarget.w > 0.5 ? depth : depth * 2.0 - 1.0)));
}

float beginRay(vec2 uv, vec2 ndc, out vec3 dir) {
    dir = viewRay(ndc);
    return sceneDistance(uv, ndc);
}
