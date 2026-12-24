uniform sampler2D uLowColor;

/**
 * A smaller march, enlarged. Where the four marches around a pixel ended at other terrain than the pixel's own,
 * only those that match are used. The terrain distance of a march is read from the depth buffer at the texel
 * the march read. Terrain further than `reach`, behind all of the smoke, is all alike.
 * `even` is for marches whose first samples differ from pixel to pixel in squares of two: those are averaged out.
 */
vec4 lowSmoke(vec2 uv, float limit, float reach, bool even) {
    ivec2 size = textureSize(uLowColor, 0);
    vec2 p = uv * vec2(size) - 0.5;
    ivec2 base = ivec2(floor(p));
    vec2 f = fract(p);
    reach = min(reach, 1.0e5);
    float here = min(limit, reach);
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
        float difference = abs(min(sceneDistance(at, at * 2.0 - 1.0), reach) - here);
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
    if (agree && even) {
        vec2 half_ = 0.5 / vec2(size);
        return 0.25 * (textureLod(uLowColor, uv + half_, 0.0) + textureLod(uLowColor, uv - half_, 0.0)
                + textureLod(uLowColor, uv + vec2(half_.x, -half_.y), 0.0) + textureLod(uLowColor, uv + vec2(-half_.x, half_.y), 0.0));
    }
    return agree ? blended : matched > 0.0 ? matching / matched : best;
}
