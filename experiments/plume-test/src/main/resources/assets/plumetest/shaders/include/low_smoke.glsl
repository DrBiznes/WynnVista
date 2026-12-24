uniform sampler2D uLowColor;

/**
 * A smaller march, enlarged. Where the four marches around a pixel ended at other terrain than the pixel's own,
 * only those that match are used. The terrain distance of a march is read from the depth buffer at the texel
 * the march read.
 */
vec4 lowSmoke(vec2 uv, float limit) {
    ivec2 size = textureSize(uLowColor, 0);
    vec2 p = uv * vec2(size) - 0.5;
    ivec2 base = ivec2(floor(p));
    vec2 f = fract(p);
    float here = min(limit, 1.0e5);
    float same = 0.08 * here + 1.0;
    vec4 blended = vec4(0.0);
    vec4 matching = vec4(0.0);
    float matched = 0.0;
    vec4 best = vec4(0.0);
    float bestDifference = INF;
    bool agree = true;
    for (int i = 0; i < 4; i++) {
        ivec2 o = ivec2(i & 1, i >> 1);
        ivec2 texel = clamp(base + o, ivec2(0), size - 1);
        vec4 colour = texelFetch(uLowColor, texel, 0);
        vec2 at = (vec2(texel) + 0.5) / vec2(size);
        float difference = abs(min(sceneDistance(at, at * 2.0 - 1.0), 1.0e5) - here);
        if (difference < bestDifference) {
            bestDifference = difference;
            best = colour;
        }
        float weight = (o.x == 0 ? 1.0 - f.x : f.x) * (o.y == 0 ? 1.0 - f.y : f.y);
        if (difference > same) agree = false;
        else {
            matching += colour * (weight + 0.02);
            matched += weight + 0.02;
        }
        blended += colour * weight;
    }
    return agree ? blended : matched > 0.0 ? matching / matched : best;
}
