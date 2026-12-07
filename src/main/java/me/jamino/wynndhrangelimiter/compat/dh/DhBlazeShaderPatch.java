package me.jamino.wynndhrangelimiter.compat.dh;

/**
 * Small, checked edits to the two DH 3.4.0 Blaze terrain shaders. DH's own varyings take locations 0 to 8
 * (7 and 8 carry its model texture coordinates), so the mask's varying is put at location 9.
 */
public final class DhBlazeShaderPatch {
    public static final String VERTEX = "distanthorizons:terrain/blaze/vert";
    public static final String FRAGMENT = "distanthorizons:terrain/blaze/frag";
    private static final String MARKER = "wynnvistaWorldXZ";

    private DhBlazeShaderPatch() {}

    public static String patch(String id, String source) {
        if (!VERTEX.equals(id) && !FRAGMENT.equals(id)) return source;
        if (source.contains(MARKER)) throw new IllegalArgumentException("DH terrain shader already patched");
        String result = source.replace("\r\n", "\n");
        if (VERTEX.equals(id)) {
            result = replaceOnce(result,
                    "layout(location = 8) flat out uint vUsesModelUv;",
                    "layout(location = 8) flat out uint vUsesModelUv;\nlayout(location = 9) out vec2 wynnvistaWorldXZ;");
            result = replaceOnce(result,
                    "ivec3 relOffset = uModelOffset - uCorseCameraPos;",
                    "wynnvistaWorldXZ = vPosition.xz + vec2(uModelOffset.xz);\n    ivec3 relOffset = uModelOffset - uCorseCameraPos;");
        } else {
            result = replaceOnce(result,
                    "layout(location = 8) flat in uint vUsesModelUv;",
                    "layout(location = 8) flat in uint vUsesModelUv;\nlayout(location = 9) in vec2 wynnvistaWorldXZ;");
            result = replaceOnce(result,
                    "uniform sampler2D uBlockAtlas;",
                    "uniform sampler2D uBlockAtlas;\n\nlayout(std140) uniform WynnVistaMask {\n    vec4 wynnvistaRects[8];\n    int wynnvistaRectCount;\n};");
            result = replaceOnce(result,
                    "void main()\n{\n    fragColor = vertexColor;",
                    "void main()\n{\n    if (wynnvistaRectCount >= 0) {\n        bool allowed = false;\n        for (int i = 0; i < wynnvistaRectCount; ++i) {\n            vec4 r = wynnvistaRects[i];\n            allowed = allowed || (wynnvistaWorldXZ.x >= r.x && wynnvistaWorldXZ.x < r.z\n                && wynnvistaWorldXZ.y >= r.y && wynnvistaWorldXZ.y < r.w);\n        }\n        if (!allowed) discard;\n    }\n    fragColor = vertexColor;");
        }
        return result;
    }

    private static String replaceOnce(String source, String anchor, String replacement) {
        int index = source.indexOf(anchor);
        if (index < 0 || source.indexOf(anchor, index + anchor.length()) >= 0) {
            throw new IllegalArgumentException("Unexpected DH shader anchor: " + anchor);
        }
        return source.substring(0, index) + replacement + source.substring(index + anchor.length());
    }
}
