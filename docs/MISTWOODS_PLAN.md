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
2. **Rim.** The mist piles up against the citadel's ring wall and the eastern mountains. It may spill over the low walls (see 5) (the industrial wall towards Timasca, the wall and castles towards Hyloch) if it goes over the top of the wall and down its far side. It must never pass through a wall.
3. **Cover.** From outside and above it hides the forest floor and the lower trees. To be tuned later.
4. **Where it is seen.** From outside the woods and from above the canopy. For a camera inside the biome's fog the effect is faded out and the biome's fog takes over.
5. **Mistfalls** (decided 2026-12-01, in place of "dropped for now"; built, see step 3 under "Next steps"). Mist pours over the industrial wall and down its far side towards Timasca, most of it beside the citadel, and on Hyloch's side through the gate between the two towers beside the citadel, into Highlands Gate. Over the top of a wall and down its far side is allowed; through a wall never is. Still dropped for now: the flow around the trunks.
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

- The map: the top-height field, the outline, the spills and mistfalls over the industrial wall and through Highlands Gate, how near a wall a column is, each outside column's distance from the mist; in a second tile, the ground and the mistpools on it.
- The shader: the eroded body with billows, the sun's light through the mist, steps that shorten at the surface, the hand-over to the biome's fog; spilt mist in strands that run with it; mistpools shaded on the terrain.
- The march is free of grain and dots on the live server, with and without a shader pack (judged by the maintainer, 2026-12-01): no grain that stays with the screen, crests that fade into the air, and spilt mist without dots along its sides.

Differences from the approach above:

- **No new noise texture.** The billows are made from the noise texture that exists, as the distance of its value from the middle, which is 0 along creases and rounded between them. A Perlin-Worley texture would need a second 3D texture in the effect pass; it is the next thing to try if the billows are too soft.
- **Hardly any spill on Hyloch's side by the rule.** Hyloch stands higher than its wall and the castles there are not walls, so by the map's rule (lower ground behind a wall) nothing goes over them, and the mist piles up against them. The one place it goes over there is placed by hand: the gate between the two towers beside the citadel, into Highlands Gate, which is Hyloch's mistfall (decided 2026-12-01).
- **The colour is a constant**, not the biome's fog colour: the client knows that only inside the biome. It is a little greyer than the sage first chosen (0.89, 0.94, 0.90), which read as mint once the sky's blue was taken out of the light.

## Next steps (decided 2026-12-01)

In this order:

1. **Light and colour.** How the mist is lit and what colour it has, by day, at sunset and at night, with and without a shader pack. First pass done (2026-12-01): no clipped tops without a pack, the same look under all supported packs in the fixture (see WORLD_EFFECTS.md, "Mistwoods mist", Light). Not yet seen on the live server. How light reaches into the mist for a camera inside it does not matter: the effect is only seen from outside and goes out inside the biome's fog.
2. **Borders and spills.** Where the mist ends and where it goes over, above all around Timasca and along the industrial district's border wall, towards the south-east border. Also how the mist behaves where it stands against the citadel, which is far higher than it, as the citadel's wall comes to the two low borders beside it: Hyloch's side and the industrial side. First pass done (2026-12-01, fixture only; see WORLD_EFFECTS.md, "Mistwoods mist", Borders and Spills):
   - **South.** Left as it was (decided 2026-12-01): the mist runs on for 56 blocks past the map's south side, over the wall to the wastelands (about z -425) and a little into them. The wastelands are not playable, barriers stand at the wall, so mist past it is fine for now. A fade before the wall was built and taken out again the same day. The wall is not in the mask and not in the LOD cache either, so its height could not be measured; ending the mist at it would need its line and height from the live server.
   - **Beside the citadel.** The mist stood 50 to 60 blocks over the industrial wall there. It now comes down to the wall as it does along the rest of it.
   - **Along the walls.** No cliff: the top rises from a wall by 0.35 blocks per block and steeper further in, the billows are damped within 30 blocks of a wall, and the outline comes on over 8 blocks.
   - **Spills.** Lobes that go round the ends of their stretch of wall, in place of a square; no stretch under 24 blocks unless placed by hand.
   - **Spilt mist can be seen.** It is three times as dense as the body, and damping the billows no longer lowers the surface: spilt mist used to lie 5 to 12 blocks lower than the map put it, under the top of the wall it came over.
   - **Left alone.** The pour through Highlands Gate, and the east and south-east mountains.
   - Open: the look on the live server; the check under Complementary Reimagined and BSL, which is run once the borders are final (so far: no pack and Wynn-Photon).
3. **Mistfalls and mistpools.** First pass done, the placement decided (2026-12-02; fixture only, no pack and Wynn-Photon; see WORLD_EFFECTS.md, "Mistwoods mist", Spills and Mistpools):
   - **Industrial wall.** The mistfall is the high wall from z -572 south to its corner at the bend, z -508 (decided 2026-12-02; to z -520 until 2026-12-03): the mist stands up to 8 blocks over it there and comes down 14 blocks deep behind it. North of z -572, beside the citadel, is Timasca's main gate, which quests use: nothing goes over there. The fall was first built at that gate (z -631 to -575, `MIST_EASE`, now 0), and before that with the citadel's height, 9 to 17 blocks over the wall, which buried the wall and the buildings behind it (`mwx4-*`).
   - **Strands.** All spilt mist is now strands that are long the way it runs and narrow across it and run on with it at 2.7 blocks a second, with 85% of the mist missing between them (it was tongues without a direction, with half missing): a fall and not a blanket, and the buildings behind it read through the gaps. `SPILL_DENSE` stays 3; 2 was tried with the strands and the fall through the gate could hardly be seen.
   - **Highlands Gate.** The fall is as wide as the gate for the 26 blocks between the towers, then fans out over the road, by 0.75 blocks on either side per block, with a round end 43 to 78 blocks from the gate, and a pool around it. As first tried it kept the gate's width for 85 blocks and read as a chute (`mwg7-*`).
   - **Two more on Hyloch's side** (2026-12-02), each with its pool: over the bank east of the towers (x -1368 to -1334), and over the wall east of the castle north of Aldwell (x -1216 to -1186), where the ground behind is 10 blocks lower. These are the places where the ground past the line is lower or level; the placement of all four mistfalls is decided (2026-12-02).
   - **Mistpools.** Mist 0.9 blocks deep on the ground, spreading 46 blocks from spilt mist and 95 from the foot of a mistfall, running down slopes and round houses. Not marched: shaded on the terrain the pixel shows, over the last 12 blocks of the ray, from the ground's height, which the map now ships in a second tile. A marched layer was not built: the march's mist has no skin (10 blocks to full density) and its steps are longer than a pool is deep. Not thinned near the camera. The pools are Hyloch's: at spilt mist that came over the industrial wall there is 30% of a pool (`MIST_POOL_LINE`), which leaves hardly any in Timasca, built up to the wall as it is, and none at its main gate.
   - **The box** reaches down to y 28 (it was y 36): Timasca's ground behind the wall is at about y 33.
   - **Pools rebuilt as height fog** (2026-12-02), after the first look on the live server at Highlands Gate: the pool stood as a box of mist around every plant and had an edge at every block. The map now holds the ground without plants, evened out, and the shader adds up the mist under a surface 0.9 blocks over it. Seen in the fixture only from 50 blocks off (`pe5-*`): it has no terrain nearer than some 30 blocks, so the look at one's feet and around grass is open until seen on the live server.
   - **Mistfalls rebuilt as falls** (2026-12-03; fixture only, no pack at noon and sunset and Wynn-Photon at noon; see WORLD_EFFECTS.md, "Mistwoods mist", Spills and mistfalls). As built on 2026-12-02 a fall was a curve in the map's top that took 30 blocks to come down 50, with the body's soft edge: a faint haze in front of the industrial wall, and a slide seen from the side (`mf0-*`). Now the map gives the shader the blocks past the wall and the height the mist came over at, and the shader shapes the fall: level over the wall, then a sheet that plunges down its far side, 5 to 10 blocks thick with a skin, denser than what lies on the ground; strands, lumps and fraying that run with the mist, out over the lip at 1.5 blocks a second and down at up to 9; and a bank that rolls at its foot (`mf3-*`, `mf4-*`, `mf5-wynn-*`). The placement, the reach and the pools are as they were. The "Strands" above are replaced by this. Falling mist is thinned for a camera within 36 blocks, where the rest is within 80: under a fall, and in the gate between the towers, the view is shorter than it was.
   - **A pool before the fall, and spray** (2026-12-03, after the maintainer's first look at the rebuilt falls: the top was a pillar, and the fall too contained). The mist now lies on the wall as a thin level pool, 2.5 to 3 blocks over the parapet or the gate's arch, with a level stretch behind it, and flows over from that, thin and less dense at the top; further down it turns to spray: no skin, wider along the wall, lumps that stand out, more fraying (`mg3-*`, `mg2-wynn-*`). The mist within some 40 to 55 blocks of a fall stands lower than it did, by up to 20 blocks at the gate between the towers.
   - **On the walkway, through the fence** (2026-12-03, after the maintainer's look on the live server: the industrial wall's mist did not settle on the wall, the fall began in front of the chain-link fence, and the walkway looked bare). The fence on the walkway was taken for the crest, and the fall's line ran along the middle of the walkway. Now what is one block thick does not count, the line runs along the walkway's inner edge there, and the pool lies 3.5 blocks deep on the walkway, at y 77.5, goes through the fence and falls from the walkway's outer edge down the wall's face. Against the wall the fall is 3 to 5 blocks thick, so falling mist is denser (7 times the body's, from 4.5), everything under the fall's face counts as falling, and its lumps go in half as far as out. The pool on the wall is no longer thinned around a camera above it. Its full flow is 24 blocks of wall where it was 36, since nothing spills by the rule past the stretch's south end any more; Timasca's pools changed in some 230 columns at the foot of the wall, Hyloch's not at all (pools over 2.2% as before); the other three falls go over at the heights they did (`iw7-*`, `iw7-wynn-*`; fixture only). The maintainer then found the pool too thin on the wall: 5.5 blocks deep, to the top of the fence, and denser (4 times the body's, from 2.5) (`iw8-*`, `iw8-wynn-*`).
   - **To the wall's corner, with the spray by the wall** (2026-12-03, after the maintainer's look on the live server: the industrial wall's fall stopped short of the bend and hung under a building 20 blocks from the wall, and the spray went some 14 blocks out where 10 were wanted). The fall runs to the wall's corner at full depth, spilt mist past the west line lies on the ground and not on roofs (see TERRAIN_MASKS.md), what lies on the ground ends at the foot of the wall's face, some 25 blocks from the line where it was 38 (a little of it was still left under the building, `rc2-*`), and the spray leans out and hazes less (`SPRAY_OUT` 0.2 from 0.75, `SPRAY_SKIN` 1.6 from 1.15, `SPLASH_REACH` 10 from 14). Fixture, no pack at noon: `be0-*` before, `af1-*` after, `pf-old-*` and `pf-new-*` in profile, where the spray's edge is 2 to 3 blocks nearer the wall at the foot; not measured further.
   - **Shafts and lines** (2026-12-03, after the maintainer's look on the live server). The thin shaft of mist that stood by a fall now and then is gone: the map's count of blocks past the wall ran out at the spilt mist's outline (fixture, `sb0-*` before, `wv4-*` after). For the faint rings and waves on the falls in sunlight, at the industrial wall and at Highlands Gate, the top's height is held to less than a block near and past the walls and the falls' smaller lumps have no creases; the fixture never showed those lines, so whether they are gone is open until seen on the live server.
   - Open: the look on the live server; the check under Complementary Reimagined and BSL; the falls watched in motion (measured in the fixture, not watched); pools at gates where no mist goes over (none are placed: a pool needs spilt mist to spread from); pools are not drawn past 260 to 390 blocks, where the LODs' heights no longer match the map's.
4. **Compatibility patches.** What is specific to the pairing of WynnVista and Wynn-Photon, on either side.
5. **Performance and culling** (added 2026-12-01; last, after the patches, so that it is measured on the final look of the mist). The aim is to pay for the march only where the mist can be seen:
   - **Only inside Fruma.** Fruma is ringed by a huge mountain border, so from outside it the mist is not in view and nothing of it should be drawn or marched. This needs the polygon test on the camera's position from "Fruma zone" below, with a short fade at the border. This is the largest saving and comes first.
   - **Out of view inside Fruma.** Skip the pass when the mist's volume (its map rectangle and top height) is outside the view frustum, or the camera is too far for it to show, and when the hand-over to the biome's fog is fully faded out.
   - **Cheaper where it is cheap.** Per-pixel early outs for rays that miss the volume, a cap on steps by distance, and the half-resolution path used wherever it does not show.
   - **Measure.** Frame time before and after in the fixture and on the live server, with and without a shader pack, in the three places that matter: inside the biome's fog, above the canopy, and outside the mist. Nothing here may change how the mist looks inside its view.

Not placed in that order: the hand-over at the biome's border, which has not been judged yet; the flow around the trunks, if wanted; the rest of the Fruma zone (hiding the other effects of the map for a camera in Fruma).

## Fruma zone (later)

World effects of Fruma are to be seen only from inside Fruma, and for a camera in Fruma no effect of the rest of the map is drawn. This is about effects only, not about which LODs are shown.

- `EffectRegion` asks whether an effect's anchor is inside the LOD mask's rectangles; `VisibilityMask` holds at most eight axis-aligned rectangles. Fruma's eastern border is a ridge that runs diagonally, so the zone needs a polygon.
- Planned: a polygon test on the camera's position, with a short fade, in `EffectRegion`. The polygon's corners are not chosen yet.
- The mist's culling (step 5 under "Next steps") needs this same test, so the polygon is built there first, for the mist; the other effects can use it afterwards.
