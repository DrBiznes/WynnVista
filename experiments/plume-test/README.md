# Plume test

Times two ways of drawing WynnVista's Realistic smoke plume on Minecraft 26.4: today's ray march, and a saved
picture of the smoke that is made anew a tile at a time. It needs Java 25 and is not part of the mod.

- `./run-test.sh [width height]` runs everything unattended in a development copy of the game, in a world of its own.
- Or put the built jar in a 26.4 Fabric install with Fabric API and open a singleplayer world. The timing starts
  after 20 seconds. Afterwards K changes how the plume is drawn and J runs the timing again.

Results and a picture of every case are saved in `plume-test/` in the game's folder.
