# Shader pack maintenance

Date: 2026-12-01. What in the world effects depends on a shader pack or on Iris, how much each part matters, how it breaks and how to check it. The mechanisms themselves are described in [WORLD_EFFECTS.md](WORLD_EFFECTS.md); this is the list of what has to be looked after.

## Priorities

| Tier | What | Promise |
| --- | --- | --- |
| 1 | No shader pack (vanilla, DH, Voxy) | Always works. Checked every release. |
| 1 | The generic layer: everything that needs no knowledge of a pack | Always works, with any pack. Checked every release. |
| 1 | Wynn-Photon | Everything works. Checked every release, against the Wynn-Photon version that release names. |
| 2 | BSL and Complementary: their clouds in front of effects, their fog on effects, and how strongly their water reflects effects | Kept working. Checked when the pack or Iris updates, and repaired when broken. |
| 3 | Stock Photon's cloud edges | Best effort. Not repaired: Wynn-Photon is the answer. |

Nothing new is added to tier 2 or 3: no further packs, no further per-pack features. A new need is met in the generic layer or in Wynn-Photon, where both sides are ours.

## What depends on what

| Piece | Tier | Knows about a pack? | Depends on | Code |
| --- | --- | --- | --- | --- |
| Occlusion by vanilla and LOD depth | 1 | no | DH API, Voxy mixin | `scene.glsl`, `compat/dh/DhEffectDepth`, `compat/voxy/VoxyEffectDepth` |
| Fog probe: measured fog, the sky's colour for lighting | 1 | no | the finished image only | `fog_probe*.fsh`, `EffectFog` |
| Lighting matched to the pack's sky | 1 | no | the probe; Iris `getSunPathRotation()` | `skyLight()` in `scene.glsl` |
| Water reflection pass | 1 | no | Iris `RenderTargets.getDepthTextureNoTranslucents()`, `DHCompat` depth pair | `mirror()` in `scene.glsl`, `IrisPackOptions` |
| WynnIris' Mist Woods fog | 1 | no | WynnIris fields (`biomeFogOpacity`, `biomeFogStart`, `biomeFogEnd`, the `wynncraftMistWoodsFog*` settings) | `BiomeFog`, `IrisBiomeFog` |
| DH and Voxy fog without a pack | 1 | no | DH API fog event, Voxy viewport | `FogModels.DistantHorizons`, `FogModels.Voxy` |
| Wynn-Photon: clouds, cloud distance for effects, steady edges | 1 | yes, ours | `colortex11`, `colortex12` (RGBA16F, distance in alpha), `colortex20` (R16) | `PackClouds.PHOTON`, `sceneEdge()`, `WorldEffects.resolvedDistance` |
| Photon fog formula (stock and Wynn-Photon) | 1 | yes | the `AIR_FOG_*`, `OVERWORLD_FOG_INTENSITY`, `SEA_LEVEL`, `BORDER_FOG` options | `FogModels.Photon` |
| BSL clouds | 2 | yes | `colortex4.r` as a share of the cloud range | `PackClouds.BSL`, `pack_clouds.fsh` |
| BSL fog formula | 2 | yes | the `FOG_DENSITY*`, `FOG_HEIGHT*`, `FAR_VANILLA_FOG*` options | `FogModels.Bsl` |
| Complementary clouds | 2 | yes | `colortex5.a` after the deferred passes; the Iris mixin below | `PackClouds.COMPLEMENTARY`, `IrisCloudCapture`, `MixinIrisPipelineClouds` |
| Complementary fog formula | 2 | yes | the `ATM_FOG_*`, `ATMOSPHERIC_FOG*`, `BORDER_FOG*` options | `FogModels.Complementary` |
| Reading a pack's name and options | 1 and 2 | | Iris `getCurrentPack()`, `ShaderPack.getShaderPackOptions()`, `OptionValues`, `OptionSet` | `IrisPackOptions.current` |
| Reading a pack's colour buffers | 1 and 2 | | Iris private field `IrisRenderingPipeline.renderTargets`, `RenderTarget.getMainTexture()` | `IrisPackOptions.colorTexture` |
| Reflection strength by pack | 1 and 2 | yes | `WATER_REFLECT_QUALITY`, `FRESNEL_MULTIPLIER`, `REFLECTION`, `ENVIRONMENT_REFLECTIONS`, `SKY_REFLECTIONS` | `PackWater` |
| Stock Photon's cloud distance | 3 | yes | `colortex12.x`, unsound at cloud edges and beside terrain | `PackClouds.PHOTON` |

### The Complementary mixin

`MixinIrisPipelineClouds` is one injection into `IrisRenderingPipeline.beginTranslucents`, right after the pack's deferred passes have run. It calls `IrisCloudCapture`, which copies `colortex5` into a texture of ours.

It exists because Complementary keeps the distance to its clouds in `colortex5.a` only until its composite passes, which then store something else there. By the time effects are drawn the cloud data is gone, so it has to be copied while it is there. BSL and Photon keep theirs to the end of the frame and need no copy.

- It is the only way Complementary's clouds can be put in front of effects. Without it effects are drawn over that pack's clouds.
- The copy is made only while Complementary is the running pack and an effect was in view the frame before (`WorldEffects.packCloudsWanted`). With any other pack the injection returns at once.
- Its cost is one full-view blit a frame in that case. Not measured.
- It is applied only when Iris has the shape it expects (`IrisSupport.pipelineSupported`: `beginTranslucents()`, the fields `renderTargets` and `flippedAfterTranslucent`, `CompositeRenderer.renderAll()`). On another Iris it is left out and logs `Iris pipeline hook unavailable`.

It stays, as part of tier 2, for as long as Complementary's clouds are kept.

### Reflections in water and glass

The reflection pass is generic: water is found from two depth buffers, not from anything a pack marks, so it works with every pack and is tier 1. Glass walls and portals are left out on purpose (only a level surface counts); a glass floor is taken for water.

The only per-pack part is `PackWater`: three curves of how strongly water reflects, and whether the pack's reflections are switched on. It is kept working for every recognised pack: tier 1 for Photon and Wynn-Photon, tier 2 for BSL and Complementary. If a pack renames those options the result is a reflection a little too strong or too weak, or one drawn while the pack's own are off. An unrecognised pack gets `PackWater.PHYSICAL`, and so does a recognised one until its curve is repaired.

## How things break

Two kinds of breakage, and only one of them announces itself.

**Iris changed (logged).** Every use of an Iris internal is behind a check or a catch that logs once and falls back. Search the log for these after any Iris or WynnIris update:

| Log line | What is lost |
| --- | --- |
| `Shader pack options are not readable from this Iris build` | Every pack is treated as unrecognised: fog is measured, clouds are not read. Tier 1 and 2. |
| `The shader pack's buffers are not readable from this Iris build; its clouds will not hide world effects` | Clouds in front of effects, all packs. Tier 1 and 2. |
| `The shader pack's buffers are not readable from this Iris build; world effects will not be steadied along terrain edges` | Wynn-Photon's steady edges. Tier 1. |
| `Iris pipeline hook unavailable` | Complementary's clouds. Tier 2. |
| `The shader pack's sun path is not readable` | Effects lit from the vanilla sun path. Tier 1. |
| `The shader pack's depth buffers are not readable` | Reflections in nearby water. Tier 1. |
| `Distant Horizons' depth under a shader pack is not readable` | Reflections in DH water. Tier 1. |
| `WynnIris' Mist Woods fog is not readable from this build` | Effects show through the Mist Woods fog. Tier 1. |
| `Iris DH terrain mask integration unavailable` | LOD masking under a pack with DH (see [TESTING_IRIS.md](TESTING_IRIS.md)). |

**A pack changed (silent).** Nothing can detect that a pack moved its cloud distance to another buffer, stores it differently, renamed an option or changed its fog formula. The mod goes on reading the old place and the picture is wrong. This is the part that needs a look by eye, and the reason for the checks below.

| Change in the pack | What it looks like |
| --- | --- |
| Cloud buffer moved or its contents changed | Effects drawn over the pack's clouds, or holes and blocks cut into an effect where there is no cloud, or the effect gone under a clear sky |
| An option used for recognition renamed | The log says `fog: unrecognised pack, measured` with that pack running; clouds are not read |
| A fog option renamed | Its default is assumed: the effect is fogged as if the setting had not been changed |
| Fog formula changed | The effect is clearer or hazier than the mountain it stands on |
| A reflection option renamed, or the water's curve changed | The plume's reflection is brighter or fainter than the mountain's beside it, or is there while the pack's own reflections are off |

Packs are recognised by option names (`FogModels.forPack`), with the pack's name as a second chance for Photon and BSL:

| Pack | Recognised by | Version the formulas and buffers were read from |
| --- | --- | --- |
| Complementary Reimagined / Unbound | options `BORDER_FOG_DISTANCE_OVERWORLD` and `ATM_FOG_DISTANCE` | r5.x |
| Photon, Wynn-Photon | option `AIR_FOG_MIE_DENSITY_NOON`, or "photon" in the name | v1.3b; clouds also v1.4 |
| BSL | options `FOG_DENSITY_NIGHT` and `FAR_VANILLA_FOG`, or "bsl" in the name | v10.1.8 |

## When to check

| Event | Check |
| --- | --- |
| Every WynnVista release | Tier 1: no pack, and Wynn-Photon |
| WynnIris or Iris update | The log lines above with any pack running; then tier 1 and tier 2 |
| Wynn-Photon release | Tier 1 with that version; update `scripts/wynnphoton_pack.py` to pin it |
| BSL or Complementary update | That pack's row of tier 2 |
| A user reports an effect over a cloud, a hole in an effect, or wrong fog | That pack's check, with the user's pack version |

## The checks

All in the Voxy fixture (see [TESTING_VOXY.md](TESTING_VOXY.md) for staging it). From Git Bash, with `JAVA_TOOL_OPTIONS` set as the Gradle loopback workaround needs. Screenshots land in `run-voxy/screenshots/`, the log in `run-voxy/logs/latest.log`. A pack that is not in `run-voxy/shaderpacks/` yet is copied in with `--shaderpack-source <zip or folder>`.

The view used throughout looks at Mount Wynn from 620 blocks south at noon, with the plume rising into the pack's clouds:

```
python scripts/lod_fixture.py --backend voxy run --masking --override MAIN \
  --iris --shaderpack <pack> \
  --commands 'gamemode spectator @p|time set 6000|tp @p -183 150 -1340 180 -20' \
  --timeline '300:say check' --capture-prefix <name> --ticks 330 --timeout 500
```

`<pack>` is `off` for no pack, `wynnphoton` for the pinned Wynn-Photon, or a file or folder name in `shaderpacks/`. The frame to read is `<name>-t315.png`.

**1. The log line.** `grep "World effects:" run-voxy/logs/latest.log` should give, by pack:

| Pack | Expected |
| --- | --- |
| none | `fog: Voxy's fog` (`fog: measured` with Voxy's "environmental fog" off), no mention of clouds |
| Wynn-Photon | `under the pack's clouds, fog: Photon`, and `edges steadied by the pack` with 0.10.2 or later |
| BSL | `under the pack's clouds, fog: BSL` |
| Complementary | `under the pack's clouds, fog: Complementary` |

`fog: unrecognised pack, measured` means recognition broke. A missing `under the pack's clouds` means the buffers were not found: look for the Iris log lines above.

**2. Clouds, by eye.** In the frame, where a cloud is in front of the plume the plume is hidden or weakened by it, and where the sky is clear the plume is whole. Wrong: the plume drawn across the face of a cloud; rectangular holes in the plume; no plume at all under open sky. If the pack's clouds do not reach the plume at noon, run again with `time set 12800` or a view from below (`tp @p -183 120 -1800 180 -60`).

**3. Fog, by eye and by number.** Move the camera out to where the pack's fog is thick (`tp @p -183 200 400 180 -5`, about 2,400 blocks from the peak). The plume should be as faded as the mountain under it. Adding `-Dwynnvista.effects.profile=true` to `JAVA_TOOL_OPTIONS` logs the modelled haze and fade at the foot and top of each effect every 100 frames (`Photon haze 0.01-0.00 fade 0.02-0.01`); values that stay at 0 where the mountain is plainly in fog mean an option was not read.

**4. The Mist Woods fog** (Wynn-Photon, or any pack, on WynnIris):

```
  --commands 'gamemode spectator @p|time set 6000|tp @p -183 150 -1400 180 -20' \
  --timeline '100:fillbiome -191 142 -1408 -175 158 -1392 minecraft:mushroom_fields;300:say check'
```

The log should say `under WynnIris' biome fog` or `none drawn: all 2 are in WynnIris' biome fog`, and the frame is one flat colour with no plume in it. The biome stays in the fixture's save afterwards: stand at `-183 150 -1340` for a view outside it.

**5. Reflections, by eye.** The main view has water in front of Mount Wynn. The plume's reflection should be about as strong as the mountain's and the sky's beside it, and the log line should end in `mirrored in vanilla and LOD water`. Then switch the pack's reflections off (a `<pack name>.txt` of `OPTION=value` lines beside the pack: `WATER_REFLECT_QUALITY=-1` for Complementary, `REFLECTION=0` for BSL, `ENVIRONMENT_REFLECTIONS=false` and `SKY_REFLECTIONS=false` for Photon): the plume's reflection should be gone and the log line should no longer say `mirrored`.

**6. Edges** (Wynn-Photon only): the flicker runs under "Effect edges under a shader pack" in WORLD_EFFECTS.md.

Record the pack version and date of each check in the Results section of WORLD_EFFECTS.md, as the earlier runs are.

## When something is broken

- **Tier 1:** fix it before the release.
- **Tier 2, clouds:** find where the pack now keeps its cloud distance (Iris writes the pack's transformed shaders to `run-voxy/patched_shaders/` in a fixture run; `--dump-clouds` with `--burst` saves the buffers the reader sees), then change the buffer index in `PackClouds.Kind` and the decoding in `pack_clouds.fsh`. If the pack no longer stores a distance anywhere, that pack's clouds are dropped: return null from its `clouds()` in `FogModels`, and say so in the changelog.
- **Tier 2, fog:** read the pack's fog file named in the Sources table of WORLD_EFFECTS.md, change the record in `FogModels` and its numbers in `FogModelsTest`. If the formula has become too involved to write out, make that pack's model return `measured()` true so the probe takes over; its clouds are still read.
- **Tier 2, reflections:** read how the pack's water program weighs its reflection (`gbuffers_water` in BSL and Complementary) and which option switches it off, and change that pack's branch in `PackWater.forPack` and its numbers in `PackWaterTest`.
- **Tier 3:** leave it. Stock Photon's cloud edges are what Wynn-Photon's own distance fixes.
- **Recognition:** if a pack renamed the options it is recognised by, add the new names to the two places that recognise it, `FogModels.forPack` and `PackWater.forPack`. They must agree.
