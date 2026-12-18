# WynnVista 3.0: port to Minecraft 26.4 and the game's GPU API

Date: 2026-12-18. Status: plan, nothing built. Everything under "Verified baseline" was read from the released jars (class and method signatures, shader files, `fabric.mod.json`) and from the mods' own changelogs. Nothing was compiled or run on 26.4, so every hook named here is still to be proven in the game.

## Outcome and scope

3.0 is WynnVista 2.3.0 on Minecraft 26.4, with one effect renderer that runs on both of the game's backends, Vulkan (the default since 26.4) and OpenGL (the fallback). The look is that of 2.3.0: every effect, style and config switch is kept.

Not in 3.0:

- **Faster effects.** A different marching architecture is a second phase, after 3.0 has shipped and been measured (see "After 3.0").
- **Voxy.** There is no Voxy build for 26.4 (the latest is 0.2.21-beta for 26.3, and its 0.2.20 changelog says "require opengl"). Voxy support stays in 2.x on 1.21.11 and comes to 3.x when a build exists.
- **Raw Vulkan.** The renderer goes through the game's own GPU API. Raw Vulkan would cover one backend only, hook Mojang's internal Vulkan classes, and gain nothing the effects need.
- **New effects or changed looks.**

## To decide before step 1

1. **Ship 3.0 without Voxy?** Proposed: yes, with 2.x kept on 1.21.11 for fixes while Voxy users need it.
2. **How far the OpenGL backend is supported.** Proposed: every gate below is run on both backends, since players whose shader pack breaks on Vulkan are told to pick "Prefer OpenGL".
3. **26.4 or 26.4.1.** Proposed: 26.4. DH 3.4.1 declares `"minecraft": ["26.4"]` and WynnIris 1.3.0 is listed for 26.4 only; move to 26.4.1 when both list it.

## Verified baseline

| Part | 2.3.0 | 3.0 | What changed for us |
| --- | --- | --- | --- |
| Minecraft | 1.21.11 | 26.4 | Java 25. The client ships `lwjgl-vulkan`, `lwjgl-vma` and `lwjgl-shaderc`; the window is SDL, no longer GLFW |
| Names | Yarn `1.21.11+build.3` | Mojang's own | Fabric's maven has no Yarn for 26.x and the jar is not obfuscated: every `net.minecraft` name in the mod changes |
| Loom, loader | 1.16.1, 0.18.1 | 1.20.2, 0.20.1 | DH 3.4.1 needs loader 0.20.1 |
| Fabric API | 0.140.2 | 0.169.4+26.4 | Has `LevelRenderEvents` (before and after translucent terrain, end of the main pass, before gizmos) |
| GPU API | `com.mojang.blaze3d` over OpenGL, raw GL beside it | `com.mojang.renderpearl` with `backend.opengl` and `backend.vulkan` | Device, command encoder, render passes, pipelines compiled from GLSL to SPIR-V, uniform blocks, samplers, timestamp queries |
| Distant Horizons | 3.3.3, API 7.2.0 | 3.4.1-26.4, API 7.3 | "Remove raw OpenGL rendering for MC 26.4". The Blaze3D renderer and its wrappers remain; signatures changed |
| WynnIris | 1.2.2 (Iris 1.10.8) | 1.3.0+26.4, beta (Iris 1.12.4) | Iris was rewritten to run on Vulkan too; its targets are `GpuTexture` and `GpuTextureView` |
| Sodium | 0.8.12 | 0.9.4 | Only as WynnIris' dependency |
| Better Clouds | 1.13.11 | 1.16.0-beta.6 | No raw OpenGL left in it; the class we hook is gone |
| Voxy | 0.2.16-beta | none | See scope |
| Mod Menu, Cloth Config | 17.0.0-beta.2, 21.11.153 | 22.0.0-rc.2, 26.4.173 | Config screen only |

**What the game's GPU API does not have**, read from `FrontendGpuDevice` and the `api` package:

- **3D and array textures**: "Array or 3D textures are not yet supported". The effects' noise is a 32x32x32 3D texture.
- **Loose uniforms.** A pipeline takes samplers, uniform blocks, texel buffers and push constants. The effect shaders declare 140 uniforms, 29 of them samplers, and Java sets them with 140 `program.set` calls.
- **Occlusion queries.** Only timestamps. The profile's count of second-pass pixels goes.
- **Depth blits.** There is `copyTextureToTexture` and `RenderTarget.copyDepthFrom`.
- **Compute shaders.** Not used today.

What it does have that the renderer needs: several colour attachments in one pass, separate colour and alpha blend equations, stencil tests, scissor, the R32F, RGBA16F and RGBA32F formats (that each can be drawn into on both backends is checked in step 2), depth-stencil formats, and vanilla shaders are still `#version 330` with a fullscreen-triangle include and a `RENDERPEARL_DEPTH_IS_ZERO_TO_ONE` define.

## What is kept, rewritten and dropped

Sizes today: about 7,700 lines of Java, 4,400 of GLSL, 2,200 of tests. About 540 lines in 8 files call OpenGL directly, 345 of them in `WorldEffects`.

| | Files | Work |
| --- | --- | --- |
| **Kept**, names only | `visibility/*`; `EffectArea(s)`, `EffectCulling`, `EffectRegion`, `EffectFrame`, `EffectFog`, `FogModel(s)`, `FogTable`, `BiomeFog`, `PackWater`, `PackClouds`, `EffectOption`; `ModConfig`, `ConfigScreen`; all unit tests | Mojang names |
| **Kept**, small edits | The six effect classes (`SmokePlume`, `NetherFog`, `SkyIslandsVoid`, `SkyIslandsVoidClouds`, `SkyIslandsAir`, `MistwoodsMist`) and `WorldEffect` | Nothing, if `EffectProgram.set(name, ...)` is kept as it is (see "Uniforms") |
| **Rewritten** | `WorldEffects`, `EffectProgram`, `SceneDepth`, `EffectProfile`; `LodDepth.Layer` and `CloudLayer.Layer` (GL names become texture views) | The bulk of the port |
| **Edited throughout** | All 25 shader files | Uniform blocks, the noise lookup, clip-space conventions. The maths is untouched |
| **Re-pinned** | `DhEffectDepth`, the three DH Blaze3D mixins, `DhBlazeShaderPatch`, the vanilla mixins | New signatures and anchors |
| **Redesigned** | `compat/dh/iris/*`, `compat/iris/*`, `compat/betterclouds/*` and their mixins | Their targets are gone or changed |
| **Dropped on 26.4** | `DhOpenGl*` and its two mixins; `compat/voxy/*`, its three mixins and `VoxyFixtureController` | DH has no OpenGL renderer there; Voxy has no build |

## Renderer design

**Where it runs.** As today: after `LevelRenderer.render` returns inside `GameRenderer.renderLevel`, before the hand. To prove in step 2: that DH's image and a shader pack's final pass are both in the main target by then, on both backends.

**No state to save.** The game's API has no global state, so `GlState`, the unpack resets and the re-attaching of framebuffers every frame all go. That is about 80 driver queries a frame on OpenGL today.

**Pipelines.** Blend, stencil and target layout are part of a pipeline, where they were GL state. Each effect shader therefore has up to three: drawn directly with premultiplied blending (colour `ONE, ONE_MINUS_SRC_ALPHA`, alpha `ZERO, ONE`), marched unblended into the half-size colour and distance targets, and the second pass under the stencil. Built on first use; one that fails to compile disables only its effect, as today.

**Uniforms.** Two blocks: `Scene` in `scene.glsl`, the same for every effect, and one block per effect. `EffectProgram` keeps `set(String, ...)` and writes into the block by name, with the std140 offsets worked out from the block's declaration when the shader is loaded. The effects' `upload` methods and the 140 calls then stay as they are, and a name that is misspelt is caught at load.

**Noise.** The 32x32x32 texture becomes a 2D atlas of its 32 slices, each with a one-texel border copied from its wrapped neighbours, and `noise()` reads two slices and mixes them. That is the 3D lookup done by hand and looks the same; it is two reads where there was one. Measured in step 3. If it shows, the octaves are summed into the atlas ahead of time, which belongs to "After 3.0".

**Clip space.** The game tells the shader whether depth is 0..1 (`RENDERPEARL_DEPTH_IS_ZERO_TO_ONE`, `DeviceInfo.isZZeroToOne`). `scene.glsl` already handles both for the LOD depth (`uLodParams.z`); the vanilla depth gets the same. Which way up a texture and `gl_FragCoord` are under Vulkan was not read from the jar: step 2 settles it with a test pattern.

**Depth.** `LevelTargetBundle` now has an `alwaysOnTopDepth` target of its own. If gizmos no longer clear the main depth, `MixinWorldRendererGizmoDepth` and its copy are deleted. The pair of depths around translucent blocks is taken from Fabric's before and after translucent terrain events if a texture copy is allowed at those points, else from mixins as today. 26.4 has two translucency paths, `executeOit` and `executeClassicTransparency`; whether translucents write depth in each is to be checked.

**Targets.** Half-size colour (RGBA16F) and distance (R32F) in one pass; see-through depth (R32F); pack clouds (RGBA32F); bakes; the fog probes' pair of textures; the copy of the image behind an effect (`copyTextureToTexture`); a depth-stencil texture for the second pass.

**Profile and fixture.** `GpuQueryPool` timestamps in place of GL queries. Probe readings and the fixture's pixel dumps go through `copyTextureToBuffer`.

## Other mods

**Distant Horizons, stock.**

- Depth: `getDhDepthTextureBlazeWrapper` is still there and wraps a `GpuTexture` with its view and sampler; `DhEffectDepth` hands on the view, where it took a GL name.
- Coarse filter: `RenderBufferHandler.buildRenderList` now takes `RenderParam`.
- Exact clip: `BlazeDhTerrainRenderer.render` now takes `(DhApiRenderParam, EDhApiTerrainRenderPass, list)`; `RenderPipelineBuilderWrapper.withUniformBuffer` and `RenderPassWrapper.setUniform` are unchanged, so the mask stays a uniform block.
- Shader patch: four of its five anchors still match, the three in the fragment shader among them. The vertex shader's position line does not: it is now `vertexWorldPos = vPosition.xyz + (vec3(relOffset) - uFineCameraPos)`, so how the patch gets a vertex's world x and z is worked out anew from DH's new uniforms. Varying locations 7 and 8 are now DH's own, so ours moves to 9.
- The hook that patches DH's shader source was on Yarn's `ShaderLoader.getSource`; its counterpart behind `ShaderSource.getShader` is to be found.
- `DhApiBeforeBufferRenderEvent` cannot cancel a buffer, so the filter stays a mixin.

**Distant Horizons under a shader pack.** `IrisLodRenderProgram` is gone; Iris now renders DH through DH's render-definition API (`IrisDhRenderDefinition`, `IrisDhProgram`). `TransformPatcher.patchDHTerrain` still exists. The mask's uniforms were loose and cannot be under Vulkan: how to get a block, or values in Iris' own `DrawUniforms`, into that program is a spike of its own (step 6).

**WynnIris.** Still there: the `renderTargets` and `biomeFogOpacity` fields of `IrisRenderingPipeline`, `getSunPathRotation`, `beginTranslucents`, `CompositeRenderer.renderAll`, `RenderTargets.getDepthTextureNoTranslucents`, the pack option classes. A pack buffer is read with `RenderTarget.getTextureView` and its format with `GpuTexture.getFormat`. Under Vulkan Iris drives the frame with a backend of its own; that a pass of ours can sample its textures at our point in the frame is to be proven in step 2.

**Better Clouds.** `com.qendolin.betterclouds.clouds.Renderer` is not in 1.16 and nothing in it calls OpenGL. The capture of its cloud layer is designed anew from its targets (step 7). Until then the effects are drawn as they are when no cloud layer is known.

## Steps

Each step ends at a gate, run on both backends unless it says otherwise. The yardstick for "looks the same" is step 0's captures.

0. **Baseline from 2.3.0.** Branch `2.x` off the 2.3.0 release for fixes. In the 1.21.11 fixture, with DH, capture each effect in the views listed under Results in `WORLD_EFFECTS.md`, both styles, without a pack and under Wynn-Photon, and log the effect profile for each. *Gate:* captures and timings are kept where the later steps can compare against them.
1. **Toolchain and names.** Java 25, Loom 1.20.2, the pins above, Mojang names throughout. Rendering is stubbed out: no effects, no masks. The OpenGL DH path and the Voxy code are removed from this branch. *Gate:* `gradlew build` and the unit tests pass; the game starts with DH on Vulkan and with "Prefer OpenGL"; the DH fixture scripts run.
2. **Renderer skeleton.** One pipeline that reads the vanilla depth and draws a distance pattern into the world image at the effects' point in the frame. It answers: is the hook right; depth range and which way is up; can the depth be sampled while the colour is written; is a texture copy allowed in mid-frame; does all of it hold under WynnIris. *Gate:* the same pattern on both backends, with and without a pack. This is the step that can change the plan.
3. **Uniform blocks, the noise atlas, the smoke plume.** `EffectProgram` on blocks, `scene.glsl` converted, the plume in both styles on the direct path and the half-size path with its second pass. *Gate:* the plume matches step 0 in its views; the noise's cost is measured against step 0.
4. **Distant Horizons.** LOD depth into the effects; the coarse filter and the exact clip. *Gate:* the checks of `TESTING_DH.md` (main, Light, Void, a planar cut, sampled realm transitions, cache unchanged) and the plume hidden behind LOD terrain.
5. **The other effects.** Lava fog, the void with its bake, the void's clouds with theirs, the air, the mist; the fog table and probes; seeing through glass. *Gate:* each matches step 0 without a pack.
6. **Shader packs.** The DH mask under a pack (spike first), pack lighting and the light card, steady edges from the pack's resolved distance, the pack's clouds, WynnIris' biome fog, reflections in water. *Gate:* each matches step 0 under Wynn-Photon; Complementary Reimagined is looked at.
7. **Better Clouds.** *Gate:* clouds in front of the plume hide it as in 2.3.0, or the limit is written down and 3.0 ships without.
8. **Tooling, timings, documents.** The profile and the fixture's bursts and dumps on the new API. Effect timings beside step 0's. `DEVELOPMENT.md`, the `TESTING_*` notes, `PACK_MAINTENANCE.md`, the README's requirements, the changelog, `fabric.mod.json`, the publish workflow. *Gate:* no effect is slower than in 2.3.0 by more than a run differs from the next, or the reason is known and written down.
9. **Beta.** A 3.0.0 beta on Modrinth, then a look on the live server on both backends before the release.

Steps 4, 5 and 7 do not depend on each other once 3 has passed. Step 6 needs 4 and 5.

## Risks

| Risk | Found out in | If it goes wrong |
| --- | --- | --- |
| The effects' point in the frame is wrong under Vulkan, or a pack's textures cannot be sampled there | Step 2 | Move the pass into a Fabric level event or a frame-graph pass of our own |
| The noise atlas costs more than the 3D texture did | Step 3 | Sum the octaves into the atlas; wait for 3D textures in the game's API |
| The DH mask cannot get its uniforms into Iris' DH program under Vulkan | Step 6 | Coarse filter only under a pack on Vulkan (missing strips at region edges), exact under OpenGL |
| WynnIris 1.3.0 is a beta, tested by its author on NVIDIA only, and Photon does not load on a Mac with Vulkan | Steps 2 and 6 | Mac is tested on OpenGL; pack paths are pinned to a WynnIris version as today |
| Mojang's API moves between releases (26.4.1 came nine days after 26.4) | Every update | One renderer on public classes keeps this to renames |
| OpenGL is removed from the game | Unknown; reported as planned once Vulkan is stable | Nothing to do: the same code runs on Vulkan |
| Two backends double the test matrix | Steps 2 to 7 | The fixture takes the backend as an option, so a gate is one command per backend |

## After 3.0

Not part of this port. In the order they would be tried, each gated on timings from a weak GPU or a 4K view, where the effect pass is expected to matter (on an RTX 4070 at 1920x1080 it is 0.1 to 1.5 ms in 2.3.0):

1. One pass that resolves the distance to the scene from all the depth textures, read by every effect. No change in look.
2. The noise's octaves summed ahead of time. Nearly no change in look.
3. Each effect's density and self-shadow cached in a low-resolution volume, refreshed a few slices a frame. Finest detail a little softer.
4. The blocky styles drawn as real cubes.
5. The Sky Islands' nebulae, stars and far banks baked slowly into a panorama.

## Source index

Read on 2026-12-18:

- Minecraft 26.4.1 `client.jar` and its version JSON from `piston-meta.mojang.com` (libraries, `com.mojang.renderpearl`, `com.mojang.blaze3d`, `net.minecraft.client.renderer`, `assets/minecraft/shaders`).
- From Modrinth, jar and changelog: Distant Horizons 3.4.1-26.4 and 3.4.0; WynnIris 1.3.0+26.4; Iris 1.12.3 to 1.12.5; Sodium 0.9.4; Better Clouds 1.16.0-beta.6; Voxy 0.2.19 to 0.2.21; version lists of Fabric API, Mod Menu and Cloth Config.
- `maven.fabricmc.net` metadata for Yarn, Loom, the loader and Fabric API.
- That Mojang means to remove OpenGL once Vulkan is stable is from third-party reports of its February 2026 announcement, not from a Mojang page.
