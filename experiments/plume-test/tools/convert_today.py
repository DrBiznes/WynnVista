#!/usr/bin/env python3
"""Makes the "today" side of the comparison from the shaders of the mod as they are, for Minecraft's graphics API:
loose uniforms go into a block, and scene.glsl is replaced by the test's effect_scene.glsl."""
import pathlib
import re

ROOT = pathlib.Path(__file__).resolve().parents[3]
SOURCE = ROOT / "src/main/resources/assets/wynnvista/shaders/effects"
TARGET = pathlib.Path(__file__).resolve().parents[1] / "src/main/resources/assets/plumetest/shaders/core/today"
SHADERS = ["nether_fog", "mistwoods_mist", "sky_islands_void", "sky_islands_void_bake", "sky_islands_void_clouds",
           "sky_islands_void_clouds_bake"]
# Read through the 2D noise: one slice of it with the smoothing in the shader.
NOISE_READ = re.compile(r"textureLod\(uNoise, vec3\(uv, \((slice(?: \+ 1\.0)?|slice) \+ ([01])\.5\) / NOISE_SIZE\), 0\.0\)\.r")

TARGET.mkdir(parents=True, exist_ok=True)
for name in SHADERS:
    bake = name.endswith("_bake")
    text = (SOURCE / f"{name}.fsh").read_text()
    text = text.replace("#version 330 core\n", "").replace('#include "scene.glsl"\n', "").replace('#include "effect_main.glsl"\n', "")
    text = re.sub(r'#include "(.*?)"', lambda m: (SOURCE / m.group(1)).read_text(), text)
    fields = re.findall(r"^uniform (?!sampler)(\w+) (\w+);(.*)$", text, re.M)
    text = re.sub(r"^uniform (?!sampler)\w+ \w+;.*\n", "", text, flags=re.M)
    # What a comment after a field ran on into stays behind as a comment of its own.
    text = text.replace("layout(location = 1) out float fragDistance;", "float fragDistance;")
    text = text.replace("uMirror.x < 0.5", "true").replace("uSkyMatch > 0.5", "false")
    text = text.replace("skyAt(0.0, false).rgb", "vec3(-1.0)")
    text = NOISE_READ.sub(lambda m: f"noiseSlice(uv * NOISE_SIZE + 1.0, mod(slice + {m.group(2)}.0, NOISE_SIZE))", text)
    text = text.replace("vec2 uv = (floor(q) + f * f * (3.0 - 2.0 * f) + 0.5) / NOISE_SIZE;",
                        "vec2 uv = (mod(floor(q), NOISE_SIZE) + f * f * (3.0 - 2.0 * f) + 0.5) / NOISE_SIZE;")
    text = text.replace("vec2 uv = (floor(p.xy) +", "vec2 uv = (mod(floor(p.xy), NOISE_SIZE) +")
    fields = [f for f in fields if f[1] != "uSkyMatch"]
    block = "layout(std140) uniform Effect {\n" + "".join(f"    {t} {n};\n" for t, n, _ in fields) + "};\n"
    includes = "#include <plumetest:effect_scene.glsl>\n"
    if not bake:
        includes += "#include <plumetest:effect_depth.glsl>\n"
    if re.search(r"\b(noise|fbm|noiseSlice)\(", text):
        includes += "#include <plumetest:noise.glsl>\n"
    text = ("#version 330\n#extension GL_ARB_separate_shader_objects : require\n\n// Made by tools/convert_today.py from "
            f"{name}.fsh; do not edit.\n\n{includes}\n{block}\n" + text)
    if not bake:
        text += "\nvoid main() {\n    effect();\n    if (fragColor.a < 0.002) fragColor = vec4(0.0);\n}\n"
    (TARGET / f"{name}.fsh").write_text(text)
    samplers = re.findall(r"^uniform sampler2D (\w+);", text, re.M)
    print(name, "| fields:", ", ".join(f"{t} {n}" for t, n, _ in fields), "| samplers:", samplers)
