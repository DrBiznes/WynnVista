package me.jamino.plumetest;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/** With {@code plumetest.prepare}, opens a singleplayer world to test in from the title screen, making it the first time. */
public final class TestWorld implements ClientModInitializer {
    static final boolean PREPARE = Boolean.getBoolean("plumetest.prepare");
    private static final String NAME = "plume";
    private static final long SEED = 5;

    private boolean opened;

    @Override
    public void onInitializeClient() {
        if (PREPARE) ClientTickEvents.END_CLIENT_TICK.register(this::open);
    }

    private void open(Minecraft minecraft) {
        if (opened || !(minecraft.gui.screen() instanceof TitleScreen title) || minecraft.gui.overlay() != null) return;
        opened = true;
        if (minecraft.getLevelSource().levelExists(NAME)) {
            minecraft.createWorldOpenFlows().openWorld(NAME, () -> minecraft.gui.setScreen(title));
        } else {
            LevelSettings settings = new LevelSettings(NAME, GameType.CREATIVE, LevelSettings.DifficultySettings.DEFAULT, true,
                    WorldDataConfiguration.DEFAULT);
            minecraft.createWorldOpenFlows().createFreshLevel(NAME, settings, new WorldOptions(SEED, false, false),
                    WorldPresets::createNormalWorldDimensions, title);
        }
    }

    /** Lifts the player above the trees, at mid-morning in clear weather. */
    static void prepare(Minecraft minecraft) {
        MinecraftServer server = minecraft.getSingleplayerServer();
        server.execute(() -> {
            for (String command : new String[] {"gamemode spectator @a", "tp @a 0 110 0 0 0", "time set 3000", "weather clear 1000000",
                    "gamerule advance_time false", "gamerule advance_weather false"}) {
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
            }
        });
    }
}
