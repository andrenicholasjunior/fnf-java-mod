package com.fnfcraft.client;

import com.fnfcraft.FnfCraftClient;
import com.fnfcraft.play.PlaybackException;
import com.fnfcraft.song.FileDialogs;
import com.fnfcraft.song.ImportException;
import com.fnfcraft.song.SongEntry;
import com.fnfcraft.song.SongLibrary;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * The FNF menu (opened with M in a world). It lists imported songs and lets the
 * player add a chart JSON, an Inst WAV, voice WAVs, or a complete new song.
 * After Play is pressed the screen closes and only the note lanes are drawn.
 */
public final class FnfMenuScreen extends Screen {
    private static final int COLOR_TITLE = 0xFFFF7AD9;
    private static final int COLOR_ACCENT = 0xFFC24B99;
    private static final int COLOR_PANEL = 0xC0140C22;
    private static final int COLOR_TEXT = 0xFFF2ECFA;
    private static final int COLOR_TEXT_DIM = 0xFFB9A9CC;
    private static final int COLOR_GOOD = 0xFF7CE38B;
    private static final int COLOR_WARN = 0xFFFFB347;
    private static final int COLOR_BAD = 0xFFFF8A80;

    private final SongLibrary library;
    private String status;
    private boolean statusError;

    private int selected = -1;
    private int scroll = 0;
    private String deleteArmedId;
    private long deleteArmedUntil;

    private Button newSongButton;
    private Button addChartButton;
    private Button addInstButton;
    private Button addVoicesButton;
    private Button playButton;
    private Button deleteButton;
    private Button backButton;

    private int panelTop;
    private int panelBottom;
    private int listX;
    private int listWidth;
    private int listTop;
    private int listBottom;
    private int listRowsTop;
    private int rowHeight = 22;
    private int visibleRows = 1;

    private int rightX;
    private int rightWidth;
    private int rightTop;
    private int rightBottom;
    private boolean compact;
    private int buttonStartY;
    private int buttonWidth;
    private int buttonHeight = 20;
    private int buttonGap = 2;
    private int buttonColumns = 1;

    public FnfMenuScreen(SongLibrary library, String status) {
        super(Component.literal("FNF Menu"));
        this.library = library;
        this.status = status == null || status.isBlank()
                ? "Select a song, or add a new chart JSON and WAV."
                : status;
    }

    @Override
    protected void init() {
        super.init();

        List<SongEntry> songs = songs();
        if (songs.isEmpty()) {
            selected = -1;
            scroll = 0;
        } else {
            if (selected < 0) {
                selected = 0;
            }
            if (selected >= songs.size()) {
                selected = songs.size() - 1;
            }
        }

        int contentWidth = Math.max(180, Math.min(620, width - 16));
        int contentX = (width - contentWidth) / 2;
        int gap = 10;
        int leftWidth = Math.max(90, Math.round(contentWidth * 0.44f));
        int rightColumnWidth = contentWidth - leftWidth - gap;

        panelTop = 40;
        panelBottom = Math.max(panelTop + 80, height - 28);

        listX = contentX;
        listWidth = leftWidth;
        listTop = panelTop;
        listBottom = panelBottom;
        rowHeight = 22;
        listRowsTop = listTop + 20;
        int rowsHeight = Math.max(rowHeight, listBottom - 2 - listRowsTop);
        visibleRows = Math.max(1, rowsHeight / rowHeight);

        rightX = listX + leftWidth + gap;
        rightWidth = rightColumnWidth;
        rightTop = panelTop;
        rightBottom = panelBottom;

        compact = (panelBottom - panelTop) < 250;
        buttonColumns = compact ? 2 : 1;
        buttonStartY = panelTop + (compact ? 36 : 80);
        int innerWidth = Math.max(20, rightWidth - 14);
        buttonWidth = buttonColumns == 1 ? innerWidth : Math.max(20, (innerWidth - 4) / 2);

        newSongButton = addButton("New song...", 0, this::importNewSong);
        addChartButton = addButton("Add chart...", 1, this::attachChart);
        addInstButton = addButton("Add Inst...", 2, this::attachInst);
        addVoicesButton = addButton("Add voices...", 3, this::attachVoices);
        playButton = addButton("Play", 4, this::playSelected);
        deleteButton = addButton("Delete", 5, this::deleteSelected);
        backButton = addButton("Back to game", 6, this::onClose);

        ensureSelectedVisible();
        updateButtons();
    }

    private Button addButton(String label, int index, Runnable action) {
        int column = buttonColumns == 1 ? 0 : index % 2;
        int row = buttonColumns == 1 ? index : index / 2;
        int x = rightX + 7 + column * (buttonWidth + 4);
        int y = buttonStartY + row * (buttonHeight + buttonGap);
        Button button = Button.builder(Component.literal(label), b -> action.run())
                .bounds(x, y, buttonWidth, buttonHeight)
                .build();
        addRenderableWidget(button);
        return button;
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        // The menu draws its own flat background in extractRenderState().
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        graphics.fillGradient(0, 0, width, height, 0xEE1B0B2D, 0xEE07050D);

        drawPanel(graphics, listX, listTop, listWidth, listBottom - listTop);
        drawPanel(graphics, rightX, rightTop, rightWidth, rightBottom - rightTop);
        drawList(graphics, mouseX, mouseY);
        drawDetails(graphics);
        drawHeader(graphics);

        // Draws the buttons on top of the panels.
        super.extractRenderState(graphics);

        drawStatus(graphics);
    }

    private void drawHeader(GuiGraphicsExtractor graphics) {
        drawCentered(graphics, title.getString(), 8, COLOR_TITLE, true);
        String hint = fit("Arrow keys or D F J K: hit notes  |  M: close menu", width - 16);
        drawCentered(graphics, hint, 22, COLOR_TEXT_DIM, true);
    }

    private void drawCentered(GuiGraphicsExtractor graphics, String text, int y, int color, boolean shadow) {
        graphics.text(font, text, width / 2 - font.width(text) / 2, y, color, shadow);
    }

    private void drawPanel(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
        graphics.fill(x, y, x + w, y + h, COLOR_PANEL);
        graphics.fill(x, y, x + w, y + 1, COLOR_ACCENT);
        graphics.fill(x, y + h - 1, x + w, y + h, 0x55FFFFFF);
        graphics.fill(x, y, x + 1, y + h, 0x22FFFFFF);
        graphics.fill(x + w - 1, y, x + w, y + h, 0x22FFFFFF);
    }

    private void drawList(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        List<SongEntry> songs = songs();
        graphics.text(font, "SONGS (" + songs.size() + ")", listX + 8, listTop + 6, COLOR_ACCENT, false);

        if (library == null) {
            graphics.text(font, "Songs folder unavailable.", listX + 10, listRowsTop + 4, COLOR_BAD, false);
            graphics.text(font, "Check the game log.", listX + 10, listRowsTop + 16, COLOR_TEXT_DIM, false);
            return;
        }

        if (songs.isEmpty()) {
            graphics.text(font, "No songs yet.", listX + 10, listRowsTop + 4, COLOR_TEXT, false);
            graphics.text(font, fit("Use New song... to add a chart and WAV.", listWidth - 20),
                    listX + 10, listRowsTop + 16, COLOR_TEXT_DIM, false);
            return;
        }

        int rowsEnd = listRowsTop + visibleRows * rowHeight;
        boolean overList = mouseX >= listX && mouseX < listX + listWidth && mouseY >= listRowsTop && mouseY < rowsEnd;

        for (int row = 0; row < visibleRows; row++) {
            int index = scroll + row;
            if (index >= songs.size()) {
                break;
            }

            SongEntry entry = songs.get(index);
            int rowY = listRowsTop + row * rowHeight;
            boolean isSelected = index == selected;
            boolean isHovered = overList && mouseY >= rowY && mouseY < rowY + rowHeight;

            if (isSelected) {
                graphics.fill(listX + 2, rowY + 1, listX + listWidth - 2, rowY + rowHeight - 1, 0x66C24B99);
                graphics.fill(listX + 2, rowY + 1, listX + 5, rowY + rowHeight - 1, COLOR_TITLE);
            } else if (isHovered) {
                graphics.fill(listX + 2, rowY + 1, listX + listWidth - 2, rowY + rowHeight - 1, 0x22FFFFFF);
            }

            int textWidth = Math.max(20, listWidth - 34);
            graphics.text(font, fit(entry.title(), textWidth), listX + 10, rowY + 7,
                    isSelected ? 0xFFFFFFFF : COLOR_TEXT, false);

            // Green dot: ready to play. Amber dot: needs a chart or Inst WAV.
            int dotX = listX + listWidth - 17;
            int dotY = rowY + 9;
            graphics.fill(dotX, dotY, dotX + 6, dotY + 6, entry.isPlayable() ? COLOR_GOOD : COLOR_WARN);
        }

        int total = songs.size();
        if (total > visibleRows) {
            int trackX = listX + listWidth - 6;
            int trackTop = listRowsTop;
            int trackHeight = visibleRows * rowHeight - 2;
            graphics.fill(trackX, trackTop, trackX + 3, trackTop + trackHeight, 0x33FFFFFF);

            int thumbHeight = Math.max(10, (int) ((float) trackHeight * visibleRows / total));
            int maxScroll = Math.max(1, total - visibleRows);
            int thumbY = trackTop + (int) ((trackHeight - thumbHeight) * ((float) scroll / maxScroll));
            graphics.fill(trackX, thumbY, trackX + 3, thumbY + thumbHeight, COLOR_ACCENT);
        }
    }

    private void drawDetails(GuiGraphicsExtractor graphics) {
        graphics.text(font, "SELECTED", rightX + 8, rightTop + 6, COLOR_ACCENT, false);

        if (library == null) {
            graphics.text(font, "Nothing to show.", rightX + 8, rightTop + 21, COLOR_BAD, false);
            return;
        }

        SongEntry entry = selectedEntry();
        if (entry == null) {
            graphics.text(font, "Nothing selected.", rightX + 8, rightTop + 21, COLOR_TEXT_DIM, false);
            return;
        }

        int innerWidth = Math.max(20, rightWidth - 16);
        graphics.text(font, fit(entry.title(), innerWidth), rightX + 8, rightTop + 21, COLOR_TEXT, true);

        if (compact) {
            return;
        }

        String chartLine;
        int chartColor;
        if (entry.chart() == null) {
            chartLine = entry.chartError() != null ? "Chart error: " + entry.chartError() : "Chart: missing";
            chartColor = COLOR_BAD;
        } else {
            chartLine = "Chart: " + entry.noteCount() + " notes | BPM "
                    + formatNumber(entry.chart().bpm()) + " | Speed " + formatNumber(entry.chart().speed());
            chartColor = COLOR_TEXT_DIM;
        }

        String instLine = entry.hasInst() ? "Inst: inst.wav" : "Inst: missing - use Add Inst";
        int instColor = entry.hasInst() ? COLOR_GOOD : COLOR_WARN;

        String voiceLine = entry.voiceFiles().isEmpty()
                ? "Voices: none"
                : "Voices: " + entry.voiceFiles().size() + " file" + (entry.voiceFiles().size() == 1 ? "" : "s");
        String lengthLine = "Length: " + (entry.hasChart() ? formatTime(entry.lengthMs()) : "?");

        graphics.text(font, fit(chartLine, innerWidth), rightX + 8, rightTop + 35, chartColor, false);
        graphics.text(font, fit(instLine, innerWidth), rightX + 8, rightTop + 46, instColor, false);
        graphics.text(font, fit(voiceLine, innerWidth), rightX + 8, rightTop + 57, COLOR_TEXT_DIM, false);
        graphics.text(font, fit(lengthLine, innerWidth), rightX + 8, rightTop + 68, COLOR_TEXT_DIM, false);
    }

    private void drawStatus(GuiGraphicsExtractor graphics) {
        String text = fit(status == null ? "" : status, width - 20);
        int color = statusError ? COLOR_BAD : 0xFFBDE8FF;
        drawCentered(graphics, text, height - 17, color, true);
    }

    private String fit(String text, int maxWidth) {
        if (text == null) {
            return "";
        }
        if (maxWidth <= 0 || font.width(text) <= maxWidth) {
            return text;
        }

        String ellipsis = "...";
        int end = text.length();
        while (end > 0 && font.width(text.substring(0, end)) + font.width(ellipsis) > maxWidth) {
            end--;
        }
        return text.substring(0, end) + ellipsis;
    }

    private static String formatNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.001) {
            return String.valueOf(Math.round(value));
        }
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String formatTime(double milliseconds) {
        if (!Double.isFinite(milliseconds) || milliseconds <= 0.0) {
            return "0:00";
        }
        long totalSeconds = Math.round(milliseconds / 1000.0);
        return String.format(Locale.ROOT, "%d:%02d", totalSeconds / 60, totalSeconds % 60);
    }

    // ------------------------------------------------------------------
    // List interaction
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x();
        double mouseY = event.y();
        if (event.button() == 0 && !songs().isEmpty() && mouseX >= listX && mouseX < listX + listWidth
                && mouseY >= listRowsTop && mouseY < listRowsTop + visibleRows * rowHeight) {
            int row = (int) ((mouseY - listRowsTop) / rowHeight);
            int index = scroll + row;
            if (index >= 0 && index < songs().size()) {
                if (selected != index) {
                    selected = index;
                    disarmDelete();
                }
                ensureSelectedVisible();
                updateButtons();
            }
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (library != null && mouseX >= listX && mouseX < listX + listWidth
                && mouseY >= listTop && mouseY < listBottom) {
            int maxScroll = Math.max(0, songs().size() - visibleRows);
            int next = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(verticalAmount)));
            if (next != scroll) {
                scroll = next;
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_M) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    // ------------------------------------------------------------------
    // Actions
    // ------------------------------------------------------------------

    private void importNewSong() {
        if (library == null) {
            setError("The songs folder could not be opened. Check the game log.");
            return;
        }

        List<Path> files;
        try {
            files = FileDialogs.open("New song: select chart JSON and WAV audio", true, true, true);
        } catch (Throwable t) {
            setError("Could not open the file picker: " + describe(t));
            return;
        }
        if (files.isEmpty()) {
            return;
        }

        try {
            List<SongEntry> added = library.importFiles(files);
            disarmDelete();

            if (added.isEmpty()) {
                setError("No songs were added.");
            } else if (added.size() == 1) {
                SongEntry entry = added.get(0);
                selectById(entry.id());
                if (entry.isPlayable()) {
                    setInfo("Added " + entry.title() + ". Press Play to start.");
                } else {
                    setInfo("Added " + entry.title() + ", but it has no Inst WAV. Use Add Inst... to attach one.");
                }
            } else {
                selectById(added.get(added.size() - 1).id());
                boolean allReady = added.stream().allMatch(SongEntry::isPlayable);
                if (allReady) {
                    setInfo("Added " + added.size() + " songs.");
                } else {
                    setInfo("Added " + added.size() + " songs. Some have no Inst WAV yet.");
                }
            }
        } catch (ImportException e) {
            setError(e.getMessage());
        }

        ensureSelectedVisible();
        updateButtons();
    }

    private void attachChart() {
        SongEntry entry = selectedEntry();
        if (entry == null) {
            return;
        }

        List<Path> files;
        try {
            files = FileDialogs.open("Select a chart JSON", false, true, false);
        } catch (Throwable t) {
            setError("Could not open the file picker: " + describe(t));
            return;
        }
        if (files.isEmpty()) {
            return;
        }

        try {
            SongEntry updated = library.attachChart(entry, files.get(0));
            disarmDelete();
            selectById(updated.id());
            setInfo("Chart set for " + updated.title() + ".");
        } catch (ImportException e) {
            setError(e.getMessage());
            library.reload();
            selectById(entry.id());
        }

        updateButtons();
    }

    private void attachInst() {
        SongEntry entry = selectedEntry();
        if (entry == null) {
            return;
        }

        List<Path> files;
        try {
            files = FileDialogs.open("Select an Inst WAV", false, false, true);
        } catch (Throwable t) {
            setError("Could not open the file picker: " + describe(t));
            return;
        }
        if (files.isEmpty()) {
            return;
        }

        try {
            SongEntry updated = library.attachInst(entry, files.get(0));
            disarmDelete();
            selectById(updated.id());
            setInfo("Inst WAV set for " + updated.title() + ". Press Play to start.");
        } catch (ImportException e) {
            setError(e.getMessage());
            library.reload();
            selectById(entry.id());
        }

        updateButtons();
    }

    private void attachVoices() {
        SongEntry entry = selectedEntry();
        if (entry == null) {
            return;
        }

        List<Path> files;
        try {
            files = FileDialogs.open("Select voice WAV files", true, false, true);
        } catch (Throwable t) {
            setError("Could not open the file picker: " + describe(t));
            return;
        }
        if (files.isEmpty()) {
            return;
        }

        try {
            SongEntry updated = library.attachVoices(entry, files);
            disarmDelete();
            selectById(updated.id());
            setInfo("Added " + files.size() + " voice file" + (files.size() == 1 ? "" : "s")
                    + " to " + updated.title() + ".");
        } catch (ImportException e) {
            setError(e.getMessage());
            library.reload();
            selectById(entry.id());
        }

        updateButtons();
    }

    private void playSelected() {
        SongEntry entry = selectedEntry();
        if (entry == null || !entry.isPlayable() || minecraft == null) {
            return;
        }

        try {
            FnfCraftClient.startPlayback(minecraft, entry);
            disarmDelete();
            minecraft.gui.setScreen(null);
        } catch (PlaybackException e) {
            setError("Could not play: " + e.getMessage());
            updateButtons();
        }
    }

    private void deleteSelected() {
        SongEntry entry = selectedEntry();
        if (entry == null || library == null) {
            return;
        }

        long now = System.currentTimeMillis();
        boolean armed = entry.id().equals(deleteArmedId) && now < deleteArmedUntil;
        if (!armed) {
            deleteArmedId = entry.id();
            deleteArmedUntil = now + 3500L;
            setInfo("Click Delete again to remove " + entry.title() + ".");
            updateButtons();
            return;
        }

        String deletedTitle = entry.title();
        try {
            library.delete(entry);
            disarmDelete();
            selectById(null);
            setInfo("Deleted " + deletedTitle + ".");
        } catch (ImportException e) {
            setError(e.getMessage());
            library.reload();
            selectById(entry.id());
        }

        updateButtons();
    }

    // ------------------------------------------------------------------
    // State helpers
    // ------------------------------------------------------------------

    private List<SongEntry> songs() {
        return library == null ? List.of() : library.songs();
    }

    private SongEntry selectedEntry() {
        List<SongEntry> songs = songs();
        if (selected < 0 || selected >= songs.size()) {
            return null;
        }
        return songs.get(selected);
    }

    private void selectById(String id) {
        List<SongEntry> songs = songs();
        if (songs.isEmpty()) {
            selected = -1;
            scroll = 0;
            return;
        }

        if (id != null) {
            for (int i = 0; i < songs.size(); i++) {
                if (songs.get(i).id().equals(id)) {
                    selected = i;
                    break;
                }
            }
        }

        if (selected < 0) {
            selected = 0;
        }
        if (selected >= songs.size()) {
            selected = songs.size() - 1;
        }
        ensureSelectedVisible();
    }

    private void ensureSelectedVisible() {
        List<SongEntry> songs = songs();
        int maxScroll = Math.max(0, songs.size() - visibleRows);
        if (selected >= 0) {
            if (selected < scroll) {
                scroll = selected;
            }
            if (selected >= scroll + visibleRows) {
                scroll = selected - visibleRows + 1;
            }
        }
        scroll = Math.max(0, Math.min(maxScroll, scroll));
    }

    private void disarmDelete() {
        deleteArmedId = null;
        deleteArmedUntil = 0L;
    }

    private void updateButtons() {
        if (newSongButton == null) {
            return;
        }

        SongEntry entry = selectedEntry();
        boolean hasSelection = entry != null;

        newSongButton.active = library != null;
        addChartButton.active = hasSelection && library != null;
        addInstButton.active = hasSelection && library != null;
        addVoicesButton.active = hasSelection && library != null;
        deleteButton.active = hasSelection && library != null;
        backButton.active = true;

        playButton.active = hasSelection && entry.isPlayable();
        if (!hasSelection) {
            playButton.setMessage(Component.literal("Play"));
        } else if (!entry.hasChart()) {
            playButton.setMessage(Component.literal("Play (needs chart)"));
        } else if (!entry.hasInst()) {
            playButton.setMessage(Component.literal("Play (needs Inst)"));
        } else {
            playButton.setMessage(Component.literal("Play"));
        }

        boolean armed = hasSelection && entry.id().equals(deleteArmedId)
                && System.currentTimeMillis() < deleteArmedUntil;
        deleteButton.setMessage(Component.literal(armed ? "Delete? Click again" : "Delete"));
    }

    private void setInfo(String message) {
        status = message;
        statusError = false;
    }

    private void setError(String message) {
        status = message == null || message.isBlank() ? "Something went wrong." : message;
        statusError = true;
    }

    private static String describe(Throwable throwable) {
        Throwable cause = throwable;
        while (cause != null && (cause.getMessage() == null || cause.getMessage().isBlank())
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause == null) {
            return "Unknown error.";
        }
        String message = cause.getMessage();
        return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
    }
}
