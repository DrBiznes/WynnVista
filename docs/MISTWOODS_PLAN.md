# Mistwoods mist: restart plan

Date: 2026-12-01. The body of the mist is built on the branch `mistwoods-restart`, has been run in the fixture and has been seen on the live server, with and without a shader pack (see "Built so far"). It is the foundation the rest is built on; what comes next, in order, is under "Next steps". The first version (`MistwoodsMist`, `mistwoods_mist.fsh`, branch `mistwoods`, 2026-11-20) is to be replaced; its terrain mask (`masks/mistwoods.wvmask`) and the mask tool are kept.

## Why the first version is dropped

Seen in the fixture runs `mw1-*` to `mw7-*`: it reads as a sheet of tinted glass, not mist.

- Its top is a constant height (y 102) with a few blocks of noise added, so it has a waterline.
- It is lit only by depth below the top. Nothing shades the hollows between billows.
- It is thin and even, so the lower trees show through everywhere.
- y 102 is in the tips of the lower trees. It is too low.

## Decided (2026-12-01)

1. **Height.** The mist goes up into the crowns of the giant trees. The biome's fog is on everywhere inside the woods, platforms included, so from outside the mist has to cover the same space.
2. **Rim.** The mist piles up against the citadel's ring wall and the eastern mountains. It may spill over the low walls (the industrial wall towards Timasca, the wall and castles towards Hyloch) if it goes over the top of the wall and down its far side. It must never pass through a wall.
3. **Cover.** From outside and above it hides the forest floor and the lower trees. To be tuned later.
4. **Where it is seen.** From outside the woods and from above the canopy. For a camera inside the biome's fog the effect is faded out and the biome's fog takes over.
5. **Dropped for now.** The mistfalls and the flow around the trunks. The body comes first.
6. **Fruma zone.** Later. See below.

## The biome's fog (what the effect must respect)

Read from WynnIris' sources (`clptvn/WynnIris`, branch `1.21.11`) on 2026-12-01. Not run.

- The fog is the server's biome, not a resource pack shader: the woods are a redefined `minecraft:mushroom_fields` whose environment attributes set a fog colour and near fog start and end distances. Without a shader pack the game draws it as its ordinary distance fog.
- Under a shader pack WynnIris draws it again as a pass of its own (`WynncraftBiomeFogRenderer`), when the camera's biome is `mushroom_fields` (`MixinFogRenderer`). Linear between the fog's start and end over the opaque depth; sky pixels fully fogged; the colour lifted to a brightness of at least 0.12; opacity eased by 5% a frame on entering and leaving.
- WynnIris has settings for it: on or off, density (0 to 100), a minimum fog end distance, and a reduction of the sun's tint.
- Either way it is on the screen, for a camera inside the biome, and gone one step outside.
- WynnIris also has "ambience" packs: regions (box, circle or polygon, with a priority) that switch the shader pack or its options while the player is inside. A pack could change a shader pack's own fog inside the woods. None is shipped in the repository.

**The biome's outline is not the mist's outline** (decided 2026-12-01). The biome is laid out coarsely and does not follow the shape of the woods: on the live server WynnIris' fog comes on too early along the borders to Timasca and the highlands. The mist keeps the outline from the terrain mask and may lie outside the biome. It is the bridge between the two: where the camera is in the mist but not yet in the biome's fog, the mist itself is what fogs the view. The mask is not recorded again for biomes.

Open: how high the biome reaches.

## Approach

What shipped games do for a body of low cloud or valley mist seen from outside is a ray-marched layer between a floor and a top that are both given as height data (Guerrilla's Nubis, 2015 to 2022; Red Dead Redemption 2's fog map with a far ray-march). The parts:

- **A top-height field, baked by the mask tool**, in place of a constant height: highest over the middle of the basin, held against the citadel's wall and the mountains, coming down to the height of each low wall at the rim, with tongues that go over a low wall and sink and thin out on its far side.
- **Density as a smooth shape that is then eroded** by cell noise: billowy at the top, wispy lower down. The present noise texture (32 texels a side, smooth) is too soft for this; a Perlin-Worley texture is needed.
- **Light from the sun through the mist**: a few samples towards the sun, or a top-down depth baked with the map, so the hollows between billows are in shade. Brighter towards the sun at thin edges.
- **Stable sampling**: jittered steps, the half-resolution path that exists.
- **Hand-over to the biome's fog**: a cross-fade, not a switch on position. The effect fades out as the biome's fog fades in (the camera's biome being the woods', at the pace WynnIris eases its fog), and is drawn in full wherever that fog is off, also for a camera standing in the mist outside the biome. Its colour is the biome's fog colour, so that the hand-over does not change the colour of the mist.

## Built so far (2026-12-01)

On the branch `mistwoods-restart`, from master. Described in [WORLD_EFFECTS.md](WORLD_EFFECTS.md), "Mistwoods mist", and [TERRAIN_MASKS.md](TERRAIN_MASKS.md), "Mistwoods map".

- The map: the top-height field, the outline, the spill over the industrial wall, each outside column's distance from the mist.
- The shader: the eroded body with billows, the sun's light through the mist, steps that shorten at the surface, the hand-over to the biome's fog.
- The march is free of grain and dots on the live server, with and without a shader pack (judged by the maintainer, 2026-12-01): no grain that stays with the screen, crests that fade into the air, and spilt mist without dots along its sides.

Differences from the approach above:

- **No new noise texture.** The billows are made from the noise texture that exists, as the distance of its value from the middle, which is 0 along creases and rounded between them. A Perlin-Worley texture would need a second 3D texture in the effect pass; it is the next thing to try if the billows are too soft.
- **Hardly any spill on Hyloch's side.** Hyloch stands higher than its wall and the castles there are not walls, so by the map's rule (lower, open ground behind a wall) nothing goes over them, and the mist piles up against them. The one place the rule lets it over is 10 blocks between the two towers beside the citadel, into Highlands Gate.
- **The colour is a constant**, not the biome's fog colour: the client knows that only inside the biome. It is a little greyer than the sage first chosen (0.89, 0.94, 0.90), which read as mint once the sky's blue was taken out of the light.

## Next steps (decided 2026-12-01)

In this order:

1. **Light and colour.** How the mist is lit and what colour it has, by day, at sunset and at night, with and without a shader pack. First pass done (2026-12-01): no clipped tops without a pack, the same look under all supported packs in the fixture (see WORLD_EFFECTS.md, "Mistwoods mist", Light). Not yet seen on the live server. How light reaches into the mist for a camera inside it does not matter: the effect is only seen from outside and goes out inside the biome's fog.
2. **Borders and spills.** Where the mist ends and where it goes over, above all around Timasca and along the industrial district's border wall, towards the south-east border. Also how the mist behaves where it stands against the citadel, which is far higher than it, as the citadel's wall comes to the two low borders beside it: Hyloch's side and the industrial side.
3. **Compatibility patches.** What is specific to the pairing of WynnVista and Wynn-Photon, on either side.
4. **Performance and culling** (added 2026-12-01; last, after the patches, so that it is measured on the final look of the mist). The aim is to pay for the march only where the mist can be seen:
   - **Only inside Fruma.** Fruma is ringed by a huge mountain border, so from outside it the mist is not in view and nothing of it should be drawn or marched. This needs the polygon test on the camera's position from "Fruma zone" below, with a short fade at the border. This is the largest saving and comes first.
   - **Out of view inside Fruma.** Skip the pass when the mist's volume (its map rectangle and top height) is outside the view frustum, or the camera is too far for it to show, and when the hand-over to the biome's fog is fully faded out.
   - **Cheaper where it is cheap.** Per-pixel early outs for rays that miss the volume, a cap on steps by distance, and the half-resolution path used wherever it does not show.
   - **Measure.** Frame time before and after in the fixture and on the live server, with and without a shader pack, in the three places that matter: inside the biome's fog, above the canopy, and outside the mist. Nothing here may change how the mist looks inside its view.

Not placed in that order: the hand-over at the biome's border, which has not been judged yet; the mistfalls and the flow around the trunks, if wanted; the rest of the Fruma zone (hiding the other effects of the map for a camera in Fruma).

## Fruma zone (later)

World effects of Fruma are to be seen only from inside Fruma, and for a camera in Fruma no effect of the rest of the map is drawn. This is about effects only, not about which LODs are shown.

- `EffectRegion` asks whether an effect's anchor is inside the LOD mask's rectangles; `VisibilityMask` holds at most eight axis-aligned rectangles. Fruma's eastern border is a ridge that runs diagonally, so the zone needs a polygon.
- Planned: a polygon test on the camera's position, with a short fade, in `EffectRegion`. The polygon's corners are not chosen yet.
- The mist's culling (step 4 under "Next steps") needs this same test, so the polygon is built there first, for the mist; the other effects can use it afterwards.
