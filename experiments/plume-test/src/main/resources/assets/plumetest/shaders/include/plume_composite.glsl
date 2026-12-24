layout(std140) uniform PlumeComposite {
    vec4 uFade;          // x: share of the saved picture over the low-resolution march, y: share of the newer picture
    mat4 uOlderClip;     // camera-relative world, as the camera is now -> that picture's clip space
    mat4 uNewerClip;
    vec4 uOlderPlane;    // xyz: the plane's normal, w: its distance from the camera as it is now
    vec4 uNewerPlane;
};
