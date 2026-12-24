uniform sampler2D uOlder;
uniform sampler2D uNewer;

/**
 * A saved picture stands on a plane through the plume's middle, facing where the camera was when it was
 * begun, so it shifts as the plume would when the camera moves a little.
 */
vec4 picture(sampler2D image, mat4 toClip, vec4 plane, vec3 dir, float limit) {
    float facing = dot(plane.xyz, dir);
    if (facing < 0.05) return vec4(0.0);
    float t = plane.w / facing;
    if (t <= 0.0) return vec4(0.0);
    vec4 clip = toClip * vec4(dir * t, 1.0);
    vec2 at = clip.xy / clip.w * 0.5 + 0.5;
    if (clip.w <= 0.0 || at.x <= 0.0 || at.y <= 0.0 || at.x >= 1.0 || at.y >= 1.0) return vec4(0.0);
    return textureLod(image, at, 0.0) * smoothstep(-20.0, 20.0, limit - t);
}

vec4 savedSmoke(vec3 dir, float limit) {
    return mix(picture(uOlder, uOlderClip, uOlderPlane, dir, limit), picture(uNewer, uNewerClip, uNewerPlane, dir, limit), uFade.y);
}
