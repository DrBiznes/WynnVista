# Terrain masks

Date: 2026-10-07. Branch `feature/sky-islands-effects`.

A terrain mask is a record of which blocks of one area of the Wynncraft map are filled. World effects that have to know where the ground is in three dimensions (the underside of a floating island, the gap between two islands, an overhang) cannot get that from the depth buffer, which only knows the first surface along each view ray. The mask is recorded once from the live server with a development build, kept in the repository, and reduced to whatever an effect needs.

Masks so far:

| Area | File | Box (blocks) | Recorded |
| --- | --- | --- | --- |
| Sky Islands | `masks/sky_islands.wvmask` (2.0 MB) | x 704..1535, y 0..255, z -5008..-4369 | 2026-10-07, 2,080 of 2,080 chunks |
| Mistwoods | `masks/mistwoods.wvmask` (1.9 MB) | x -1728..-913, y 0..255, z -1040..-465 | 2026-11-20, 1,761 of 1,836 chunks. The 75 missing are the east edge (x -1008..-913, z -768..-465), in the province's mountains. The south stops at z -465, at the wall to the wastelands, which could not be passed |

## What is recorded

For every block position in a chunk-aligned box, over the world's whole height, at one block resolution:

- **Visible**: any block that is drawn. Air, barriers, light blocks and structure voids are left out (`BlockRenderType.INVISIBLE`).
- **Fluid**: any block holding water or lava, including waterlogged blocks. A waterlogged stair is in both.
- **Leaves** (from 2026-11-20, for the Mistwoods): any block in the tag `minecraft:leaves`. What is left of a tree without them is its trunk and boughs, so a canopy can be told from the wood that carries it.

It comes from the chunks the client has loaded, so it is the real server terrain, not LOD data. Not recorded: entities (Wynncraft builds some decoration from display entities), block types, and anything the server changes later.

## Recording a mask

The recorder is `scripts/maskdump/MaskDump.java`. It is kept outside the mod's sources and is not in any released jar.

1. Set the area in `MaskDump.java`: `NAME`, and the chunk bounds `MIN_CHUNK_X`, `MAX_CHUNK_X`, `MIN_CHUNK_Z`, `MAX_CHUNK_Z` (block coordinate divided by 16, rounded down). Leave a margin of a few chunks around the area the effect covers.
2. Copy the file to `src/main/java/me/jamino/wynndhrangelimiter/debug/MaskDump.java`.
3. In `WynndhrangelimiterClient.onInitializeClient`, after `MOD.initialize();`, add `me.jamino.wynndhrangelimiter.debug.MaskDump.register();`.
4. Set `mod_version=2.1.0-dev` (the current version with `-dev`) in `gradle.properties`, so the jar cannot be mistaken for a release.
5. `gradlew build`, and put `build/libs/WynnVista-<version>-dev.jar` into the `mods` folder of a Modrinth profile in place of the released WynnVista.
6. Join Wynncraft and fly over the area. Recording runs by itself on a Wynncraft server while the player is within 600 blocks of the box; nothing is sent to the server.
   - A chat line reports every 5% of the chunks.
   - `/wvmask` shows the progress and the block coordinates of the nearest chunk still missing.
   - `/wvmask save` writes now. It is also written every minute, on leaving the server, and when the last chunk is recorded.
   - `/wvmask reset` starts again.
   - Progress is kept between sessions: the file is read back on the next start.
7. The output is in the profile folder under `wynnvista-mask/`: `<name>.wvmask`, and `<name>_preview.png`, a top-down picture with the height of the highest block as brightness, black for void and red for chunks not yet recorded.
8. Copy `<name>.wvmask` to `masks/`, check it with `scripts/mask_tool.py` (below), and add it to the table above.
9. Undo steps 2 to 4 (`git checkout -- gradle.properties src/main/java/.../WynndhrangelimiterClient.java` and delete the copied class). Commit any change to the recorder itself in `scripts/maskdump/`.

A chunk is recorded once, the first time it is seen loaded. A chunk the server sent incompletely would stay that way until `/wvmask reset`; this has not been observed.

## File format

`.wvmask` is gzip. Inside, big-endian:

| Bytes | Content |
| --- | --- |
| 8 | `WVMASK2\n` (`WVMASK1\n` in `sky_islands.wvmask`, which has no leaves) |
| 6 x 4 | ints `minX`, `minY`, `minZ`, `sizeX`, `sizeY`, `sizeZ` |
| `sizeX/16 * sizeZ/16` | one byte per chunk, 1 when recorded; x runs first, then z |
| `ceil(sizeX * sizeY * sizeZ / 8)` | visible blocks, one bit each |
| the same again | fluid blocks, one bit each |
| the same again, `WVMASK2` only | leaves (the block tag `minecraft:leaves`), one bit each; every one is also a visible block |

A block's bit index is `(y * sizeZ + z) * sizeX + x`, with x, y and z counted from the minimum corner; the lowest bit of each byte comes first.

## Reading a mask

`scripts/mask_tool.py` (needs numpy and Pillow):

```
python scripts/mask_tool.py masks/sky_islands.wvmask info
python scripts/mask_tool.py masks/sky_islands.wvmask preview --name sky_islands
```

`info` prints the box, the chunks missing, the block counts and how the blocks are spread over height. `preview` writes three top-down pictures (four for a mask with leaves: the fourth is the highest block that is not a leaf) to `build/mask-preview/`: the highest block of each column, the lowest, and the number of separate layers (a layer starts wherever a filled block has an empty one beneath it). `Mask` in the same file loads the two bit sets as numpy arrays indexed `[y, z, x]`.

## Reduced map

Effects do not read the mask. `mask_tool.py reduce` turns it into a picture with one texel per block column, shipped as a mod asset and bound as `uTerrainMap` to an effect that names it in `WorldEffect.terrainMap()`. Both Sky Islands effects do, with the map below; the Mistwoods have a map of their own kind (see Mistwoods map).

```
python scripts/mask_tool.py masks/sky_islands.wvmask reduce --out src/main/resources/assets/wynnvista/textures/effects/sky_islands.png
```

| Channel | Content |
| --- | --- |
| Red | Height below which the column's lowest run of blocks faces the void: the top of that run, or the lowest block of a neighbouring column if that is lower (of the eight neighbours, the highest). 0 for a column with no block. Terrain between green and red is an underside or a cliff over the void. Not read by an effect at present |
| Green | y of the column's lowest block; 255 for a column with no block |
| Blue | For a column with no block, the distance to the nearest column with one, in quarter blocks (up to 63.75); 0 elsewhere. The updrafts rise only where it is above 0 |
| Alpha | Nearness of a waterfall into the void: 255 on a column of water at least 8 blocks high that reaches down to y 2 or lower, falling to 0 over 16 blocks. Spray rises around it and the updrafts keep away |

The texel of block column `x, z` is `x - minX, z - minZ`, with the box of the mask. `sky_islands.png` is 832 x 640 and 419 KB. When the mask is recorded again the map has to be regenerated; `SkyIslandsVoidTest` checks its size and two known columns.

A 2D map was chosen over a 3D texture or distance field because the effects it is meant for are not marched: they ask whether a terrain pixel is on an underside, or how far a point is from the nearest island. Half of the area's columns have more than one layer, but what matters to light and wind coming from below is the lowest one.

## Mistwoods map

The mist of the Mistwoods (`MistwoodsMist`) needs other things from its mask than the Sky Islands effects: how high the mist stands over every column, where it ends, and where it has gone over a wall. `mask_tool.py reduce-mistwoods` writes them as one picture of two tiles of 816 x 576, one over the other (816 x 1152): the mist, described first, and under it the mistpools.

```
python scripts/mask_tool.py masks/mistwoods.wvmask reduce-mistwoods --out src/main/resources/assets/wynnvista/textures/effects/mistwoods.png --preview build/mask-preview
```

| Channel | Content |
| --- | --- |
| Red | y of the mist's top, before the shader puts its billows on it. Past a wall mist goes over: the top of what lies on the ground there, not of the fall, which the shader shapes |
| Green | Up to a quarter of its range (64): inside the woods, how near a wall on the two hand-drawn borders is, 0 at 30 blocks and 64 at the wall. Above that: for mist that has spilt over a wall, how many blocks past the wall the column is, full at 96 blocks (`MIST_SPILL_FAR`). One value that runs on across the wall, so that the texture's filtering does not mix two meanings |
| Blue | For a column outside the outline: its distance from the nearest column inside, in half blocks, rounded down, up to 127 blocks (counted in steps of 3 and 4, so up to 6% over). 0 inside. The march's steps through clear air are no longer than it |
| Alpha | The mist's outline: 255 where there is all of it, falling to 0 over 48 blocks past the woods' edge, over 8 blocks at a wall nothing goes over, and over the reach of a spill. 0 on the map's north, west and east sides |

The second tile:

| Channel | Content |
| --- | --- |
| Red | y of the ground a mistpool lies on, in whole blocks: the top of the column's highest block that is not a leaf or a plant, evened out. 0 where no pool is on the column or beside it |
| Green | How much of a pool lies on the column, 255 in spilt mist |
| Blue | The rest of that height, in 255ths of a block. The two add up, so the texture's filtering holds for the height |
| Alpha | y at which the mist came over the wall, for the column's nearest stretch of border that spills: the lip of its mistfall. On every column, so that the texture's filtering has the same thing on both sides of a spill's outline |

The texel of block column `x, z` is `x - minX, z - minZ` in the first tile and 576 rows further down in the second. The shader reads both tiles filtered and keeps half a texel from the seam. One picture and not two, because an effect has one terrain map. `mistwoods.png` is 117 KB. `MistwoodsMistTest` checks its size and known columns. The version of 2026-11-20 (two tiles: the flow around obstacles, ledges that spill, a height walls held the deck at) is in the history of the branch `mistwoods`.

- **The woods** are where leaves below y 102, the lower canopy, cover more than 12% of the columns, averaged twice over 41 blocks: the largest such piece, with its clearings filled. Only the lower canopy counts, because the mask does not tell a cherry tree from a Mistwoods tree and Hyloch's cherry trees stand on higher ground beside the woods.
- **Two borders are lines drawn by hand** through the buildings that make them, because the mist ends there whatever grows behind them. `MIST_NORTH` runs through the wall and castles towards Hyloch and the highlands: the two towers beside the citadel (`-1408 -858`, `-1385 -858`), the castle north of Aldwell (`-1295 -885`), the wall and the castle at its east end (`-1150 -965`), then north along that castle's east side, because east of it the woods run on behind the wall. `MIST_WEST` runs through the industrial wall towards Timasca, south from the citadel's gate at about x -1636, the middle of its walkway; from z -572 to the bend, where mist goes over, it runs at x -1632, the walkway's edge on the woods' side (since 2026-12-03), because the shader keeps a fall level for 7 blocks past the line and that is then the walkway: with the line in the middle the fall was level to 3 blocks past the foot of the wall.
- **The top** is y 165 over the middle of the woods, in the crowns of the giant trees, and against the citadel's wall and the mountains, which are higher. Each block of the two lines holds the mist at a height: a castle of 140 blocks or more at any height; a wall at its own, 4 blocks more where mist goes over it. A wall's height is the highest block that is not a leaf within 4 blocks of the line, then the middle value of 21 blocks of line (a tree beside the wall or a gap in its battlements does not count), then averaged over 25 blocks of line among walls only: every step in it showed as a crease running into the woods, and the citadel's height averaged into the wall's stood the mist 50 to 60 blocks over the wall beside it. From every wall block the top may rise into the woods, by 0.35 blocks per block at the wall and 0.0065 more with every block (13 blocks at 30 from the wall, 89 at 120), and the top is the lowest of what all of them allow. So it is no cliff seen from below, it comes down to the industrial wall (y 77 to 102) over some 120 blocks as before, and it has no seams where the nearest block of line changes. Where the woods end without a wall the top sinks by up to 70 blocks as the mist thins out. Inside the lines the whole is averaged twice over 13 blocks.
- **Spills.** By itself mist goes over a stretch of border that is a wall no higher than y 110, has woods within 8 blocks, and has ground at least 4 blocks lower than its top 6 to 14 blocks behind it; a stretch of fewer than 24 blocks does not spill, since its mist would be a sheet. It also goes over stretches placed by hand (`MIST_FALLS`, each with the blocks more it stands over the line, its reach and its depth on the ground, the blocks over which it keeps its width and how fast it widens after them): Hyloch's mistfall, the gate between the two towers beside the citadel with the edge of each tower, into Highlands Gate (x -1407 to -1390; 4 blocks more, a reach of 78, 16 deep). It is as wide as the gate for 26 blocks, between the towers, and then fans out by 0.75 blocks on either side per block; at its sides it is 45% shorter than in its middle, so its end is round, and it is thinner towards its sides. Three more do not fan out and are shaped as any spill is, with their own reach in place of 44 blocks: on Hyloch's side the bank east of the towers (x -1368 to -1334; 5 blocks more, a reach of 54, 14 deep) and the wall east of the castle north of Aldwell (x -1216 to -1186; 6 more, 54, 14), and the industrial wall's mistfall into Timasca, its high stretch from z -572 to the wall's corner at the bend, z -509 (8 more, 56, 14; the reach was 50 from a line 4 blocks nearer Timasca). **To the wall's corner, and not onto a house** (2026-12-03, the maintainer on the live server: the fall stopped short of the bend and hung under a building 20 blocks from the wall). The stretch ended at z -520, where the line left the walkway's edge, and thinned out over its last 12 blocks, while the wall runs on to its corner at z -508: the line now keeps to the edge as far as the wall's south face, the stretch is z -572 to -509, and at that end the fall comes to its full density within 2 blocks and is as deep on the wall as along it (`MIST_FALLS`' tenth number). Past the end of a fall its mist spreads with every block from the wall, and spilt mist lay on whatever stood there up to the height it came over at: under the house on stilts at -1662, -512, whose roof is at y 89, it stood to y 75. Past the west line spilt mist now lies on the ground: its bed is at most 8 blocks over the lowest column within 6 (`MIST_SPILL_STANDS`, `MIST_SPILL_GROUND`); past the north line it is as it was. A little mist was still left under that house, the far end of what lies on the ground, with the lumps a fall's mist has: the industrial wall's reach is 36 where it was 56, which with the lobes is some 25 blocks from the line, the foot of the wall's face, where it was 38. Where a fan and a spill beside it meet, each column takes the one with more mist. North of z -572 the industrial wall has Timasca's main gate, and nothing goes over: `MIST_EASE`, which held the mist higher beside a castle and made a mistfall there, is 0 for both lines. Nothing else goes over on Hyloch's side: Hyloch stands higher than its wall, and the castles there are not walls. Past the line the map's top is what lies on the ground: mist as deep as the stretch has it right behind the wall (7 blocks, or what `MIST_FALLS` gives), thinner with every block, on the ground averaged over 7 blocks, never higher than it came over, so what stands higher behind the wall stands out of it; until 2026-12-01 nothing spilt where anything higher stood within 30 blocks. The fall from the wall's top down to that is not in the map's top, where until 2026-12-03 it was a curve that dropped by a block per block at 9 blocks past the line: the shader shapes it (see WORLD_EFFECTS.md, "Mistwoods mist", Spills and mistfalls) from the blocks past the line, in the green channel, and the height the mist came over at, in the second tile's alpha. `MIST_SPILL_CURVE` is still what the reach of a spill is worked out with. **The height a mistfall goes over at** is one height for its whole stretch (since 2026-12-03): the fourth number of its entry in `MIST_FALLS` over the crest of what it goes over, which is the highest of the rows of blocks along the stretch from 8 blocks inside the line to 5 past it, each row by its middle block (`MIST_LIP_ROWS`), and without what is one block thick, a fence, a pole or a post (`thick_top`: each column gets the highest level that a square of 2 by 2 columns around it reaches as a whole): y 75 at the industrial wall, whose walkway is at y 73 to 75. Until later on 2026-12-03 the chain-link fence that stands on that walkway to y 79 was the crest, and the mist lay over the top of the fence. The ground that spilt mist is laid on is taken the same way. The gate between the towers is given its height, y 80, over its arch: measured, it is the towers'. So the mist lies on the wall as a level pool 2.5 to 5.5 blocks deep: the industrial wall's the deepest, to the top of the fence on its walkway. The numbers "more" in the list above were added to the line's height and stood the mist 8 to 16 blocks over the walkway. Behind such a stretch the top is level for 22 blocks (`MIST_FALL_FLAT`) and then rises by 1.5 per block (`MIST_FALL_DRAIN`) until it is where the wall would hold it without the fall, so a fall draws the mist down around itself only. Past each end of its stretch a fall spreads to 6 blocks of wall, with none of it at the wall and all of it 25 blocks out (`MIST_FALL_WIDEN`); the pools are fed as if it did not. Its reach is 22 to 44 blocks, changing along the wall every 22 blocks, so the far edge is not a line beside the wall, and more where it comes over higher. Each column past the line takes the nearest block that spills, so the mist goes round the ends of its stretch; towards an end it is thinner, over 12 blocks, except where the end is a castle, which it leans on. There is no more of it than there is mist at the wall it comes over. With the mask as recorded 137 blocks of border spill (144 before the line was moved: 7 blocks past the south end of the industrial wall's stretch spilt by the rule): the industrial wall from z -572 to the bend at z -520, the gate and the two other stretches on Hyloch's side.
- **Past the outline, and between whole blocks** (2026-12-03). The green channel's count of blocks past the wall runs on for 4 blocks outside the spilt mist's outline (`MIST_SPILL_RIM`): with 0 there the shader drew a thin shaft of mist as high as the wall along the outline (see WORLD_EFFECTS.md, "Shafts and lines"). And the top's height is no longer rounded to whole blocks everywhere: in spilt mist and in the woods within 72 blocks of a wall (`MIST_TOP_NEAR`), on columns with at least 8/255 of the outline (`MIST_TOP_REST`), red holds the whole blocks and blue the rest, which add up under the texture's filtering. Blue is otherwise the distance to the mist, which is 0 on those columns; the shader reads that distance from a column's own texel, unfiltered, and only where the filtered outline is under 1/255, where no texel with a height in its blue can be the nearest. The file is 205 kB where it was 113.
- **Mistpools.** From every column of spilt mist that is on low ground a pool spreads over the ground: it loses 1/46 of itself per block (`MIST_POOL_REACH`), 1/95 from the foot of a mistfall (`MIST_POOL_FALL`), and 0.22 with every block the ground rises (`MIST_POOL_CLIMB`), and nothing going down. It starts as a whole pool at mist that came over the north line and as 30% of one at the west line (`MIST_POOL_LINE`): Timasca is built up to its wall. So it runs down slopes and along streets and stops at a house. It lies only on ground no more than 2 blocks higher than the lowest within 5 blocks (not on a roof, a wall or a tree, also not inside spilt mist), only past the two lines, and not below y 28, the bottom of the effect's box. **The ground under it** is not each column's own. The mask holds every block that is drawn, and around Highlands Gate a third of the columns end in grass or a flower: a column that stands 1 or 2 blocks over the eighth lowest of the 25 around it is taken for a plant on the ground and lowered to that (`MIST_POOL_PLANT`), which also takes a lone block for a plant and moves the upper edge of a step in by a block. The ground is then averaged twice over 5 blocks among the low columns (`MIST_POOL_EVEN`), so a pool lies level and goes over a step in the ground as a slope. Until 2026-12-02 the tile held each column's highest block: the pool stood a block higher around every plant and had an edge at every block (live server, Highlands Gate, under Wynn-Photon). **Where the woods end without a wall** (2026-12-04) a pool can be fed by the mist itself, in boxes placed by hand (`MIST_POOL_SEEPS`: the box, how much of a pool, its reach over level ground, the share lost per block the ground rises). In such a box every low column the mist's top stands at least half a block over feeds a pool, the pool may lie inside the lines, and inside them it goes out under mist that stands 1 to 7 blocks over the ground, where it could not be seen. One is placed: east of the castle at the east end of Hyloch's wall (x -1160 to -1040, z -1036 to -950; a whole pool, a reach of 50, 0.06 per block risen), where the woods run on north into a hollow and the mist sank into the ground at the hollow's rim and was cut at the line beside the castle, so it ended at once on the lawn north of the castle (the maintainer on the live server). The lawn is 3 to 10 blocks over the hollow's floor and lower than the mist's top at the rim, hence the small loss on the way up. 4,865 columns changed, all in the box and all in the second tile; pools over 3.0% of the map where they were over 2.2%.
- **The south side.** The mask stops at z -465, some 40 blocks short of the wall to the wastelands, and the map has mist on its last row there. The shader runs it on past the map with that row's values.

`--debug` prints, for every fourth block of the two lines, what was found there: its place, height, whether it is a castle, how far the easing beside a castle has come, whether woods are near, whether it spills and how much, the height the mist is held at, and the reach of its spill.

The numbers are constants at the head of that part of `mask_tool.py` (`MIST_*`). `MIST_TOP` has to agree with `TOP` in `mistwoods_mist.fsh` and `MistwoodsMist.TOP_Y`, `MIST_POOL_FLOOR` with `FLOOR` and `FLOOR_Y`, and `MIST_SPILL_FAR` with `FALL_FAR`.

## Mistwoods: what the mask shows

- 1,761 of 1,836 chunks. The strip that is missing is in the mountains east of the woods; the south stops at z -465, some 40 blocks short of the wall to the wastelands, which cannot be passed.
- 44.1 million visible blocks, 68,377 fluid blocks, 508,909 leaves over 19% of the columns, nearly all of them in the woods.
- The forest floor is mostly at y 40 to 63, most often about y 50. At y 60 to 100 the land around it is already solid on two sides: the citadel's plateau in the north-west and the mountains in the south-east.
- The leaves are in two tiers. 55% of them are below y 96: the gathering trees and the lower boughs of the giant trees. Between y 104 and y 128 there are few, and above that are the giant trees' crowns, up to y 215.
- The giant trunks are 16 to 25 blocks across at y 110 and their wood reaches y 180 to 252. The clearest are at about `-1389 -563`, `-1536 -538`, `-1170 -725`, `-1238 -820` and `-1405 -713`, with the Aldwell group around `-1286 -670`, `-1273 -724`, `-1313 -711` and `-1323 -679`.
- Aldwell has its ground at y 40 to 55 and platforms on every level from y 72 to about y 150.

## Sky Islands: what the mask shows

- The world there is 256 blocks high, y 0 to 255. Blocks were found from y 0 to y 254.
- 12.8% of the columns in the box hold no block at all: the void between the islands.
- The mainland around the islands is filled down to y 0.
- The islands' undersides are spikes. Half of the island columns have their lowest block at or below y 63, a quarter at or below y 32, and the longest spikes end at y 1 to 3. An effect lying on the void therefore has to sit at about y 0, with the spikes dipping into it.
- 48% of all columns have two or more layers and 12% have four or more, so a single height per column (top and underside only) would lose much of the area.
- 73,570 fluid blocks. Water is not a visible block in the mask's sense, so a waterfall through the void leaves its columns empty. 128 columns hold water at least 8 blocks high that reaches y 2 or lower: 49 waterfalls into the void, the largest group at Sky Falls (around `1416 -4578` to `1452 -4576`), where the water is over 120 blocks high.

## Future plans

- **A 3D form of the mask.** The reduced map (above) knows only the lowest layer of each column. An effect that is marched between the islands, or that has to stop under an overhang, would need a coarse 3D texture or a distance field (at 4 blocks per texel the Sky Islands box is 208 x 64 x 160, 2.1 MB at one byte per texel). Not built.
- **More areas.** Other parts of the map with vertical terrain or a void under them will need the same treatment. Each is one more row in the table above and one more `.wvmask`.
- **Choose the area in game.** The box is a set of constants, so each area needs a rebuild. `/wvmask start <name> <x1> <z1> <x2> <z2>` would let one development jar record any number of areas.
- **Build switch.** Steps 2 to 4 and 9 are done by hand. A Gradle property that adds the recorder's source folder and registers it would make a development jar one command and leave nothing to undo.
- **Recorded data to add if an effect needs it:** block light sources (for glows that follow lanterns and crystals), a few block classes (leaves, water, ice) instead of one bit, and display entities.
- **Repository size.** A `.wvmask` is about 2 MB per area. If there are many, they may be better kept outside git (a release asset), with only the reduced assets in the repository.
- **Staleness.** A mask is a snapshot. When Wynncraft changes an area, it has to be recorded again; nothing detects this.
