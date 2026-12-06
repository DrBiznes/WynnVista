// Included at the end of each world effect's shader, which defines effect(): the march of one pixel, ended at
// sceneDistance(), written to fragColor and fragDistance.
//
// Under a shader pack that tells how two surfaces share a pixel (sceneEdge() in scene.glsl), a pixel on the edge
// of terrain is marched once for each and the two are mixed by their shares, and any other pixel is marched to
// the distance the pack has resolved for it. An edge pixel is written whole (edgeOnImage() in scene.glsl). Without such a pack every pixel is marched once, as the depth
// buffers have it.
//
// An effect drawn at half resolution is drawn with this a second time, at full size, on the pixels that none
// of the half-resolution marches around them serve (halfCovers() in scene.glsl): thin bars and the gaps
// between them.

void main() {
    vec2 uv = gl_FragCoord.xy / uViewSize;
    float near;
    float far;
    float nearShare;
    bool edge = false;
    // The second pass of the half-resolution path: only the pixels its marches do not cover.
    // With uFixup 2 the stencil has left only those pixels, and nothing needs testing here.
    if (uFixup > 0.5 && uFixup < 1.5 && halfCovers(uv, uv * 2.0 - 1.0)) discard;
    if (uEdges > 0.5) {
        edge = sceneEdge(uv, uv * 2.0 - 1.0, near, far, nearShare);
        sceneOverride = near;
    }
    effect();
    if (!edge) return;
    vec4 before = fragColor;
    resetMarch();
    sceneOverride = far;
    effect();
    fragColor = edgeOnImage(uv, before, fragColor, nearShare);
}
