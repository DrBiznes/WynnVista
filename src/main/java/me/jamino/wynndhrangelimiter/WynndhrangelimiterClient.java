package me.jamino.wynndhrangelimiter;

import me.jamino.wynndhrangelimiter.debug.FixtureBurst;
import me.jamino.wynndhrangelimiter.debug.FixtureWorldCreator;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class WynndhrangelimiterClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("wynndhrangelimiter");
    private static final WynnVistaMod MOD = new WynnVistaMod();
    private static boolean fixtureAutoOpenAttempted;
    private static int fixtureAutoOpenTicks;
    private static int fixtureWorldTicks;
    private static boolean fixtureCommandsSent;
    private static boolean fixtureScreenshotTaken;
    private static Map<Integer, String> fixtureTimeline;
    private static Set<Integer> fixtureCaptureTicks;

    @Override
    public void onInitializeClient() {
        LOGGER.info("Initializing Wynn DH Range Limiter");

        MOD.initialize();

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            LOGGER.info("Player JOIN event triggered");
            MOD.onPlayerJoin(client);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            LOGGER.info("Player DISCONNECT event triggered");
            MOD.onPlayerDisconnect();
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (FixtureWorldCreator.requested()) {
                if (!FixtureWorldCreator.tick(client)) return;
            } else {
                autoOpenFixture(client);
            }
            MOD.onClientTick(client);
            autoStopFixture(client);
        });
    }

    private static void autoOpenFixture(Minecraft client) {
        String saveName = System.getProperty("wynnvista.fixture.autoload");
        if (fixtureAutoOpenAttempted || saveName == null) return;
        if (++fixtureAutoOpenTicks % 100 == 1) {
            LOGGER.info("Fixture autoload: tick={}, enabled={}, screen={}, loaded={}",
                    fixtureAutoOpenTicks, ModConfig.fixtureEnabled(),
                    client.gui.screen() == null ? "null" : client.gui.screen().getClass().getName(),
                    client.isGameLoadFinished());
        }
        if (!ModConfig.fixtureEnabled() || !(client.gui.screen() instanceof TitleScreen)) return;
        var fixturePath = me.jamino.wynndhrangelimiter.visibility.WorldContextResolver.fixturePath();
        if (fixturePath == null || !saveName.equals(fixturePath.getFileName().toString())) {
            LOGGER.warn("Autoload save name differs from designated fixture; skipping");
            fixtureAutoOpenAttempted = true;
            return;
        }
        fixtureAutoOpenAttempted = true;
        LOGGER.info("Auto-opening isolated DH fixture: {}", saveName);
        client.createWorldOpenFlows().openWorld(saveName, () -> {});
    }

    private static void autoStopFixture(Minecraft client) {
        int limit = Integer.getInteger("wynnvista.fixture.autostopTicks", 0);
        if (limit <= 0 || client.level == null
                || !me.jamino.wynndhrangelimiter.visibility.WorldContextResolver.isFixture(client)) return;
        fixtureWorldTicks++;
        runFixtureTimeline(client);
        FixtureBurst.tick(client, fixtureWorldTicks);
        String commands = System.getProperty("wynnvista.fixture.commands");
        if (fixtureWorldTicks == 40 && !fixtureCommandsSent && commands != null) {
            fixtureCommandsSent = true;
            client.getSingleplayerServer().execute(() -> {
                for (String command : commands.split("\\|")) {
                    client.getSingleplayerServer().getCommands().performPrefixedCommand(
                            client.getSingleplayerServer().createCommandSourceStack(), command.trim());
                }
            });
        }
        String screenshot = System.getProperty("wynnvista.fixture.screenshot");
        if (fixtureWorldTicks == 200 && screenshot != null && !client.gui.hud.isHidden()) client.gui.hud.toggle();
        if (fixtureWorldTicks == 250 && !fixtureScreenshotTaken && screenshot != null) {
            fixtureScreenshotTaken = true;
            Screenshot.grab(client.gameDirectory, screenshot,
                    client.gameRenderer.mainRenderTarget(), 1, message -> LOGGER.info("Fixture screenshot: {}", message.getString()));
        }
        if (fixtureWorldTicks == limit) {
            LOGGER.info("Fixture smoke test completed after {} world ticks; shutting down normally", limit);
            client.stop();
        }
    }

    private static void runFixtureTimeline(Minecraft client) {
        if (fixtureTimeline == null) {
            fixtureTimeline = new HashMap<>();
            fixtureCaptureTicks = new HashSet<>();
            String timeline = System.getProperty("wynnvista.fixture.timeline", "");
            for (String event : timeline.split(";")) {
                if (event.isBlank()) continue;
                int separator = event.indexOf(':');
                if (separator < 1 || separator == event.length() - 1) {
                    throw new IllegalArgumentException("Invalid fixture timeline event: " + event);
                }
                int tick = Integer.parseInt(event.substring(0, separator).trim());
                if (tick < 2 || fixtureTimeline.putIfAbsent(tick, event.substring(separator + 1).trim()) != null) {
                    throw new IllegalArgumentException("Invalid or duplicate fixture tick: " + tick);
                }
                for (int offset : new int[] {-1, 1, 2, 3, 5, 15}) {
                    fixtureCaptureTicks.add(tick + offset);
                }
            }
            LOGGER.info("Fixture timeline: {} teleports, {} capture ticks",
                    fixtureTimeline.size(), fixtureCaptureTicks.size());
        }
        String command = fixtureTimeline.get(fixtureWorldTicks);
        if (command != null) {
            LOGGER.info("Fixture timeline tick {}: {}", fixtureWorldTicks, command);
            // "shaders on" and "shaders off" are not the game's commands: they switch the shader pack as
            // Iris' own key does, in the middle of a run.
            if (command.equals("shaders on") || command.equals("shaders off")) {
                me.jamino.wynndhrangelimiter.compat.iris.IrisSupport.setShaders(command.endsWith("on"));
            } else client.getSingleplayerServer().execute(() -> client.getSingleplayerServer().getCommands().performPrefixedCommand(
                    client.getSingleplayerServer().createCommandSourceStack(), command));
        }
        String prefix = System.getProperty("wynnvista.fixture.capturePrefix");
        if (prefix != null && fixtureCaptureTicks.contains(fixtureWorldTicks)) {
            if (!client.gui.hud.isHidden()) client.gui.hud.toggle();
            String filename = prefix + "-t" + fixtureWorldTicks + ".png";
            Screenshot.grab(client.gameDirectory, filename,
                    client.gameRenderer.mainRenderTarget(), 1,
                    message -> LOGGER.info("Fixture timeline capture: {}: {}",
                            filename, message.getString()));
        }
    }
}
