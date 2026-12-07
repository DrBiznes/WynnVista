package me.jamino.wynndhrangelimiter.debug;

import me.jamino.wynndhrangelimiter.mixin.client.InvokerCreateWorldScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates the empty superflat fixture save without the GUI. Active only when the system property
 * {@code wynnvista.fixture.createWorld} names a save; a fixed seed keeps the world identifier stable.
 */
public final class FixtureWorldCreator {
    private static final Logger LOGGER = LoggerFactory.getLogger("wynnvista");
    private static final String SEED = "wynnvista-fixture";
    private static boolean opened;
    private static boolean confirmed;

    private FixtureWorldCreator() {}

    public static boolean requested() {
        return System.getProperty("wynnvista.fixture.createWorld") != null;
    }

    /** Called every client tick while a world is requested; returns true once creation has been started. */
    public static boolean tick(Minecraft client) {
        String name = System.getProperty("wynnvista.fixture.createWorld");
        if (name == null || confirmed) return confirmed;
        if (!opened && client.gui.screen() instanceof TitleScreen) {
            opened = true;
            LOGGER.info("Opening world creation for fixture save: {}", name);
            CreateWorldScreen.openFresh(client, () -> {});
            return false;
        }
        if (opened && client.gui.screen() instanceof CreateWorldScreen screen) {
            WorldCreationUiState creator = screen.getUiState();
            creator.setName(name);
            creator.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            creator.setAllowCommands(true);
            creator.setDifficulty(Difficulty.PEACEFUL);
            creator.setGenerateStructures(false);
            creator.setBonusChest(false);
            creator.setSeed(SEED);
            WorldCreationUiState.WorldTypeEntry flat = creator.getNormalPresetList().stream()
                    .filter(type -> type.preset() != null && type.preset().is(WorldPresets.FLAT))
                    .findFirst().orElseThrow(() -> new IllegalStateException("Superflat preset not offered"));
            creator.setWorldType(flat);
            confirmed = true;
            LOGGER.info("Creating superflat fixture save '{}' (seed '{}')", creator.getTargetFolder(), SEED);
            ((InvokerCreateWorldScreen) screen).wynnvista$createLevel();
        }
        return confirmed;
    }
}
