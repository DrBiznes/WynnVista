# Effects test

Times WynnVista's Realistic effects on Minecraft 26.4 as 2.3.0 draws them against a new way of drawing each. It
needs Java 25 and is not part of the mod.

| Name | New way |
| --- | --- |
| `plume` | a saved picture of the smoke, made anew a tile at a time, and a short march close up |
| `lava-fog` | the height profile by formula, the wisps from a texture made once |
| `mist` | a map of the surface and one of the light on it, worked out once a frame |
| `void-clouds` | real cuboids |
| `void` | the floating islands as models, the painted sky as before |

- `./run-test.sh [width height]` runs everything unattended in a development copy of the game, in a world of its own.
- Or put the built jar in a 26.4 Fabric install with Fabric API and open a singleplayer world. The timing starts
  after 20 seconds. Afterwards L goes to the next effect, K changes how it is drawn and J runs the timing again.
- `PLUME_TEST="-Dplumetest.effects=mist,void"` runs only those effects.

- `WITH_MODS=distanthorizons:3.5.0-26.4.1 ./run-test.sh` runs with mods from Modrinth, named by their versions there.
  With Distant Horizons the effects stop at its terrain too; `distant-horizons-depth` is what reading it costs.
  Give it time to make terrain with `-Dplumetest.startAfter=180`.
- `PLUME_TEST="-Dplumetest.film=true"` saves 480 frames of a flight past each effect in `plume-film/` instead.

Results and a picture of every case are saved in `plume-test/` in the game's folder. The shaders in
`shaders/core/today` are made from the mod's own by `tools/convert_today.py`.

The new ways leave out what does not change the timing much: the mist has no pools on the ground outside its walls.
