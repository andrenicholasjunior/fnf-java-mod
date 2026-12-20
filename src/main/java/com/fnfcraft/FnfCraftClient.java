package com.fnfcraft;

import com.fnfcraft.client.FnfMenuScreen;
import com.fnfcraft.client.NoteOverlayRenderer;
import com.fnfcraft.play.PlaybackController;
import com.fnfcraft.play.PlaybackException;
import com.fnfcraft.song.SongEntry;
import com.fnfcraft.song.SongLibrary;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Client entry point. M opens the FNF menu; while a song plays, the mod draws
 * only the note lanes and hides the vanilla HUD. Nothing is sent to a server.
 */
public final class FnfCraftClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("fnfcraft");
    private static final Identifier NOTES_HUD_ID = Identifier.fromNamespaceAndPath("fnfcraft", "notes");

    // Vanilla HUD parts to hide while a song plays.
    private static final Identifier[] VANILLA_HUD = {
            VanillaHudElements.MISC_OVERLAYS,
            VanillaHudElements.CROSSHAIR,
            VanillaHudElements.ARMOR_BAR,
            VanillaHudElements.HEALTH_BAR,
            VanillaHudElements.FOOD_BAR,
            VanillaHudElements.AIR_BAR,
            VanillaHudElements.MOUNT_HEALTH,
            VanillaHudElements.INFO_BAR,
            VanillaHudElements.EXPERIENCE_LEVEL,
            VanillaHudElements.INFO_BAR_FOREGROUND,
            VanillaHudElements.HOTBAR,
            VanillaHudElements.HELD_ITEM_TOOLTIP,
            VanillaHudElements.MOB_EFFECTS,
            VanillaHudElements.BOSS_BAR,
            VanillaHudElements.SLEEP,
            VanillaHudElements.DEMO_TIMER,
            VanillaHudElements.SCOREBOARD,
            VanillaHudElements.OVERLAY_MESSAGE,
            VanillaHudElements.TITLE_AND_SUBTITLE,
            VanillaHudElements.CHAT,
            VanillaHudElements.PLAYER_LIST,
            VanillaHudElements.SUBTITLES
    };

    // Alternate hit keys: D F J K for left, down, up, right.
    private static final int[] ALT_KEY_CODES = {
            InputConstants.KEY_D, InputConstants.KEY_F, InputConstants.KEY_J, InputConstants.KEY_K
    };

    private static SongLibrary library;
    private static PlaybackController playback;

    private static KeyMapping openMenuKey;
    private static KeyMapping leftKey;
    private static KeyMapping downKey;
    private static KeyMapping upKey;
    private static KeyMapping rightKey;
    private static KeyMapping[] altKeys;

    @Override
    public void onInitializeClient() {
        Path songsRoot = FabricLoader.getInstance().getConfigDir().resolve("fnfcraft").resolve("songs");
        try {
            library = new SongLibrary(songsRoot);
        } catch (IOException e) {
            LOGGER.error("Could not open the FNF songs folder {}", songsRoot, e);
            library = null;
        }

        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("fnfcraft", "main"));

        openMenuKey = register("key.fnfcraft.open_menu", InputConstants.KEY_M, category);
        leftKey = register("key.fnfcraft.lane_left", InputConstants.KEY_LEFT, category);
        downKey = register("key.fnfcraft.lane_down", InputConstants.KEY_DOWN, category);
        upKey = register("key.fnfcraft.lane_up", InputConstants.KEY_UP, category);
        rightKey = register("key.fnfcraft.lane_right", InputConstants.KEY_RIGHT, category);

        altKeys = new KeyMapping[] {
                register("key.fnfcraft.alt_left", ALT_KEY_CODES[0], category),
                register("key.fnfcraft.alt_down", ALT_KEY_CODES[1], category),
                register("key.fnfcraft.alt_up", ALT_KEY_CODES[2], category),
                register("key.fnfcraft.alt_right", ALT_KEY_CODES[3], category)
        };

        // Hide each vanilla HUD part while a song plays, and draw only the notes.
        for (Identifier id : VANILLA_HUD) {
            try {
                HudElementRegistry.replaceElement(id, original -> graphics -> {
                    if (playback == null) {
                        original.extractRenderState(graphics);
                    }
                });
            } catch (RuntimeException e) {
                LOGGER.warn("Could not hide HUD element {}", id, e);
            }
        }
        HudElementRegistry.addLast(NOTES_HUD_ID, graphics -> NoteOverlayRenderer.render(graphics, playback));

        ClientTickEvents.END_CLIENT_TICK.register(FnfCraftClient::onEndTick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> stopPlayback());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> stopPlayback());
    }

    private static KeyMapping register(String name, int keyCode, KeyMapping.Category category) {
        return KeyMappingHelper.registerKeyMapping(
                new KeyMapping(name, InputConstants.Type.KEYBOARD, keyCode, category));
    }

    /** Starts a song and hides the vanilla HUD. Call from the client thread. */
    public static void startPlayback(Minecraft client, SongEntry entry) throws PlaybackException {
        stopPlayback();
        playback = new PlaybackController(entry);
    }

    /** Stops any song and shows the vanilla HUD again. */
    public static void stopPlayback() {
        if (playback == null) {
            return;
        }

        playback.stop();
        playback = null;
    }

    private static void onEndTick(Minecraft client) {
        boolean openPressed = drain(openMenuKey);
        boolean leftPressed = drain(leftKey) | drain(altKeys[0]);
        boolean downPressed = drain(downKey) | drain(altKeys[1]);
        boolean upPressed = drain(upKey) | drain(altKeys[2]);
        boolean rightPressed = drain(rightKey) | drain(altKeys[3]);

        if (client.player == null || client.level == null) {
            stopPlayback();
            return;
        }

        if (playback != null) {
            Screen currentScreen = client.gui.screen();
            if (currentScreen != null) {
                // ESC (pause menu), chat, or another screen opened during play.
                String stoppedSong = playback.songName();
                boolean wasPauseMenu = currentScreen instanceof PauseScreen;
                stopPlayback();
                if (wasPauseMenu) {
                    client.setScreenAndShow(new FnfMenuScreen(library, "Stopped: " + stoppedSong));
                }
                return;
            }

            if (client.player.isDeadOrDying()) {
                stopPlayback();
                return;
            }

            if (leftPressed) {
                playback.press(0);
            }
            if (downPressed) {
                playback.press(1);
            }
            if (upPressed) {
                playback.press(2);
            }
            if (rightPressed) {
                playback.press(3);
            }

            playback.setHeld(0, leftKey.isDown() || altKeys[0].isDown());
            playback.setHeld(1, downKey.isDown() || altKeys[1].isDown());
            playback.setHeld(2, upKey.isDown() || altKeys[2].isDown());
            playback.setHeld(3, rightKey.isDown() || altKeys[3].isDown());

            boolean finished = playback.update(1.0 / 20.0);
            if (finished) {
                String finishedSong = playback.songName();
                stopPlayback();
                client.setScreenAndShow(new FnfMenuScreen(library, "Finished: " + finishedSong));
                return;
            }
        }

        if (openPressed && client.gui.screen() == null) {
            stopPlayback();
            String status;
            if (library == null) {
                status = "The songs folder could not be opened. Check the game log.";
            } else if (library.songs().isEmpty()) {
                status = "Click New song... and pick a chart JSON plus audio (WAV or OGG).";
            } else {
                status = "Select a song, or add a new chart JSON and audio (WAV or OGG).";
            }
            client.setScreenAndShow(new FnfMenuScreen(library, status));
        }
    }

    private static boolean drain(KeyMapping key) {
        boolean pressed = false;
        while (key.consumeClick()) {
            pressed = true;
        }
        return pressed;
    }
}
