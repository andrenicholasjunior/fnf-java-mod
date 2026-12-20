package com.fnfcraft.client;

import com.fnfcraft.play.PlaybackController;
import com.fnfcraft.play.RuntimeNote;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2fStack;

import java.util.List;

/**
 * Draws only the note lanes during play. There is no score, combo, health,
 * text, or other HUD. The vanilla HUD parts are hidden by FnfCraftClient
 * while a song plays.
 */
public final class NoteOverlayRenderer {
    private static final String NAMESPACE = "fnfcraft";
    private static final float VIEW_WIDTH = 1280.0f;
    private static final float VIEW_HEIGHT = 720.0f;
    private static final float RECEPTOR_Y = 62.0f;
    private static final float NOTE_SIZE = 78.0f;
    private static final float LANE_SPACING = 104.0f;
    private static final float OPPONENT_X = 126.0f;
    private static final float PLAYER_X = 760.0f;
    private static final float PIXELS_PER_MS = 0.45f;
    private static final float TAIL_WIDTH = 30.0f;

    private static final Identifier[] RECEPTOR_TEXTURES = {
            texture("receptor_left"), texture("receptor_down"), texture("receptor_up"), texture("receptor_right")
    };
    private static final Identifier[] NOTE_TEXTURES = {
            texture("note_left"), texture("note_down"), texture("note_up"), texture("note_right")
    };

    private static final int[] TAIL_COLORS = {
            0xD9C24B99, // left: purple
            0xD900D5E8, // down: blue
            0xD912D505, // up: green
            0xD9F9393F  // right: red
    };

    private NoteOverlayRenderer() {
    }

    private static Identifier texture(String name) {
        return Identifier.fromNamespaceAndPath(NAMESPACE, "textures/hud/" + name + ".png");
    }

    public static void render(GuiGraphicsExtractor graphics, PlaybackController playback) {
        if (playback == null || !playback.isActive()) {
            return;
        }

        int windowWidth = graphics.guiWidth();
        int windowHeight = graphics.guiHeight();
        if (windowWidth <= 0 || windowHeight <= 0) {
            return;
        }

        // Keep the 16:9 lane layout on any window size and letterbox the rest.
        float scale = Math.min(windowWidth / VIEW_WIDTH, windowHeight / VIEW_HEIGHT);
        float offsetX = (windowWidth - VIEW_WIDTH * scale) * 0.5f;
        float offsetY = (windowHeight - VIEW_HEIGHT * scale) * 0.5f;

        Matrix3x2fStack pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(offsetX, offsetY);
        pose.scale(scale, scale);

        double now = playback.elapsedMs();
        float pixelsPerMs = (float) playback.chart().speed() * PIXELS_PER_MS;

        for (int side = 0; side < 2; side++) {
            boolean playerSide = side == 1;
            float startX = playerSide ? PLAYER_X : OPPONENT_X;
            drawGlows(graphics, playback, playerSide, startX);
            drawReceptors(graphics, playback, playerSide, startX);
            drawTails(graphics, playback.notes(), now, pixelsPerMs, playerSide, startX);
            drawHeads(graphics, playback.notes(), now, pixelsPerMs, playerSide, startX);
        }

        pose.popMatrix();
    }

    private static void drawGlows(GuiGraphicsExtractor graphics, PlaybackController playback,
                                  boolean playerSide, float startX) {
        for (int lane = 0; lane < 4; lane++) {
            float x = startX + lane * LANE_SPACING;
            int hitAlpha = Math.round(playback.hitGlow(playerSide, lane) * 125.0f);
            if (hitAlpha > 3) {
                graphics.fill(Math.round(x), Math.round(RECEPTOR_Y),
                        Math.round(x + NOTE_SIZE), Math.round(RECEPTOR_Y + NOTE_SIZE),
                        (hitAlpha << 24) | 0xFFFFFF);
            }

            int missAlpha = Math.round(playback.missGlow(playerSide, lane) * 100.0f);
            if (missAlpha > 3) {
                graphics.fill(Math.round(x), Math.round(RECEPTOR_Y),
                        Math.round(x + NOTE_SIZE), Math.round(RECEPTOR_Y + NOTE_SIZE),
                        (missAlpha << 24) | 0xFF3B30);
            }
        }
    }

    private static void drawReceptors(GuiGraphicsExtractor graphics, PlaybackController playback,
                                      boolean playerSide, float startX) {
        for (int lane = 0; lane < 4; lane++) {
            boolean held = playerSide && playback.isHeld(lane);
            float size = held ? NOTE_SIZE * 0.90f : NOTE_SIZE;
            float x = startX + lane * LANE_SPACING + (NOTE_SIZE - size) * 0.5f;
            float y = RECEPTOR_Y + (NOTE_SIZE - size) * 0.5f;
            drawTexture(graphics, RECEPTOR_TEXTURES[lane], x, y, size);
        }
    }

    private static void drawTails(GuiGraphicsExtractor graphics, List<RuntimeNote> notes, double now,
                                  float pixelsPerMs, boolean playerSide, float startX) {
        for (RuntimeNote note : notes) {
            if (note.player() != playerSide || note.judged() || note.sustainMs() <= 0.0) {
                continue;
            }

            // Notes scroll up, so the hold tail trails below the note head.
            float headY = (float) (RECEPTOR_Y + (note.timeMs() - now) * pixelsPerMs);
            float tailTop = headY + NOTE_SIZE * 0.5f;
            float tailBottom = tailTop + (float) (note.sustainMs() * pixelsPerMs);
            if (tailBottom < -8.0f || tailTop > VIEW_HEIGHT + 8.0f) {
                continue;
            }

            float x = startX + note.lane() * LANE_SPACING + (NOTE_SIZE - TAIL_WIDTH) * 0.5f;
            int left = Math.round(x);
            int right = Math.round(x + TAIL_WIDTH);
            int top = Math.round(tailTop);
            int bottom = Math.round(tailBottom);
            int color = TAIL_COLORS[note.lane()];

            graphics.fill(left, top, right, bottom, color);
            graphics.fill(left + 4, top, left + 9, bottom, 0x30FFFFFF);
            graphics.fill(left - 4, top - 4, right + 4, top + 4, (color & 0x00FFFFFF) | 0xE6000000);
        }
    }

    private static void drawHeads(GuiGraphicsExtractor graphics, List<RuntimeNote> notes, double now,
                                  float pixelsPerMs, boolean playerSide, float startX) {
        for (RuntimeNote note : notes) {
            if (note.player() != playerSide || note.judged()) {
                continue;
            }

            float headY = (float) (RECEPTOR_Y + (note.timeMs() - now) * pixelsPerMs);
            if (headY + NOTE_SIZE < -4.0f || headY > VIEW_HEIGHT + 4.0f) {
                continue;
            }

            float x = startX + note.lane() * LANE_SPACING;
            drawTexture(graphics, NOTE_TEXTURES[note.lane()], x, headY, NOTE_SIZE);
        }
    }

    private static void drawTexture(GuiGraphicsExtractor graphics, Identifier texture, float x, float y, float size) {
        int x0 = Math.round(x);
        int y0 = Math.round(y);
        int x1 = Math.round(x + size);
        int y1 = Math.round(y + size);
        // Normalized texture coordinates: draw the whole texture.
        graphics.blit(texture, x0, y0, x1, y1, 0.0f, 1.0f, 0.0f, 1.0f);
    }
}
