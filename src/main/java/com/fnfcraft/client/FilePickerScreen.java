package com.fnfcraft.client;

import com.fnfcraft.song.FileDialogs;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * In-game file browser for charts and WAV files. It needs no desktop file
 * picker, so it also works when the computer reports no desktop for AWT.
 */
public final class FilePickerScreen extends Screen {
    private static final int COLOR_TITLE = 0xFFFF7AD9;
    private static final int COLOR_ACCENT = 0xFFC24B99;
    private static final int COLOR_PANEL = 0xC0140C22;
    private static final int COLOR_TEXT = 0xFFF2ECFA;
    private static final int COLOR_TEXT_DIM = 0xFFB9A9CC;
    private static final int COLOR_BAD = 0xFFFF8A80;
    private static final int COLOR_INFO = 0xFFBDE8FF;

    private final Screen parent;
    private final boolean multiple;
    private final boolean json;
    private final boolean wav;
    private final Consumer<List<Path>> onPicked;
    private final Set<Path> selected = new LinkedHashSet<>();

    private Path directory;
    private Path downloads;
    private List<FileDialogs.Entry> entries = List.of();
    private String error;
    private int scroll = 0;

    private int panelX;
    private int panelW;
    private int panelTop;
    private int panelBottom;
    private int listTop;
    private int rowHeight = 20;
    private int visibleRows = 1;

    private Button upButton;
    private Button confirmButton;

    public FilePickerScreen(Screen parent, String title, boolean multiple, boolean json, boolean wav,
                            Consumer<List<Path>> onPicked) {
        super(Component.literal(title));
        this.parent = parent;
        this.multiple = multiple;
        this.json = json;
        this.wav = wav;
        this.onPicked = onPicked;
    }

    @Override
    protected void init() {
        super.init();

        if (directory == null) {
            directory = FileDialogs.startDirectory();
        }
        if (downloads == null) {
            Path candidate = directory.getParent() == null ? null : directory.resolveSibling("Downloads");
            if (candidate == null || !Files.isDirectory(candidate)) {
                String home = System.getProperty("user.home");
                candidate = home == null ? null : Path.of(home, "Downloads");
            }
            downloads = candidate != null && Files.isDirectory(candidate) ? candidate : null;
        }

        int contentWidth = Math.max(180, Math.min(620, width - 16));
        panelX = (width - contentWidth) / 2;
        panelW = contentWidth;
        panelTop = 34;
        panelBottom = Math.max(panelTop + 90, height - 28);
        listTop = panelTop + 22;
        rowHeight = 20;
        visibleRows = Math.max(1, (panelBottom - 28 - listTop) / rowHeight);

        int count = 3 + (downloads != null ? 1 : 0) + (multiple ? 1 : 0);
        int gap = 4;
        int innerX = panelX + 7;
        int innerWidth = Math.max(40, panelW - 14);
        int buttonWidth = Math.max(20, (innerWidth - gap * (count - 1)) / count);
        int buttonY = panelBottom - 25;
        int x = innerX;

        upButton = addButton("Up", x, buttonY, buttonWidth, this::goUp);
        x += buttonWidth + gap;
        addButton("Home", x, buttonY, buttonWidth, this::goHome);
        x += buttonWidth + gap;
        if (downloads != null) {
            addButton("Downloads", x, buttonY, buttonWidth, () -> navigate(downloads));
            x += buttonWidth + gap;
        }
        if (multiple) {
            confirmButton = addButton("Add selected (0)", x, buttonY, buttonWidth, this::addSelected);
            x += buttonWidth + gap;
        }
        addButton("Cancel", x, buttonY, buttonWidth, this::cancel);

        load();
        updateWidgets();
    }

    private Button addButton(String label, int x, int y, int w, Runnable action) {
        Button button = Button.builder(Component.literal(label), b -> action.run())
                .bounds(x, y, w, 20)
                .build();
        addRenderableWidget(button);
        return button;
    }

    // ------------------------------------------------------------------
    // File system
    // ------------------------------------------------------------------

    private void load() {
        try {
            entries = FileDialogs.list(directory, json, wav);
            error = null;
        } catch (Exception e) {
            entries = List.of();
            error = "Could not read this folder: " + describe(e);
        }
        clampScroll();
    }

    private void navigate(Path target) {
        if (target == null || !Files.isDirectory(target)) {
            error = "That folder is no longer available.";
            return;
        }
        directory = target.toAbsolutePath().normalize();
        selected.clear();
        scroll = 0;
        error = null;
        FileDialogs.rememberDirectory(directory);
        load();
        updateWidgets();
    }

    private void goUp() {
        Path parentDir = directory.getParent();
        if (parentDir != null) {
            navigate(parentDir);
        }
    }

    private void goHome() {
        String home = System.getProperty("user.home");
        if (home != null) {
            navigate(Path.of(home));
        }
    }

    private void toggle(Path file) {
        if (!selected.remove(file)) {
            selected.add(file);
        }
    }

    private void addSelected() {
        if (selected.isEmpty()) {
            return;
        }
        finish(List.copyOf(selected));
    }

    private void finish(List<Path> files) {
        if (files.isEmpty() || minecraft == null) {
            return;
        }
        FileDialogs.rememberDirectory(directory);
        List<Path> chosen = List.copyOf(files);
        onPicked.accept(chosen);
        minecraft.gui.setScreen(parent);
    }

    private void cancel() {
        if (minecraft != null) {
            minecraft.gui.setScreen(parent);
        }
    }

    @Override
    public void onClose() {
        cancel();
    }

    private void clampScroll() {
        int maxScroll = Math.max(0, entries.size() - visibleRows);
        scroll = Math.max(0, Math.min(maxScroll, scroll));
    }

    private void scrollBy(int amount) {
        int maxScroll = Math.max(0, entries.size() - visibleRows);
        int next = Math.max(0, Math.min(maxScroll, scroll + amount));
        if (next != scroll) {
            scroll = next;
        }
    }

    private void updateWidgets() {
        if (upButton != null) {
            upButton.active = directory != null && directory.getParent() != null;
        }
        if (confirmButton != null) {
            confirmButton.active = !selected.isEmpty();
            confirmButton.setMessage(Component.literal("Add selected (" + selected.size() + ")"));
        }
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        // The picker draws its own flat background in extractRenderState().
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        graphics.fillGradient(0, 0, width, height, 0xEE1B0B2D, 0xEE07050D);

        String header = title.getString();
        graphics.text(font, header, width / 2 - font.width(header) / 2, 8, COLOR_TITLE, true);

        drawPanel(graphics, panelX, panelTop, panelW, panelBottom - panelTop);
        String folder = fit("Folder: " + directory, panelW - 16);
        graphics.text(font, folder, panelX + 8, panelTop + 6, COLOR_TEXT_DIM, false);

        drawList(graphics, mouseX, mouseY);

        // Draws the buttons on top of the panel.
        super.extractRenderState(graphics);

        String footer;
        int footerColor;
        if (error != null) {
            footer = fit(error, width - 20);
            footerColor = COLOR_BAD;
        } else {
            footer = multiple
                    ? "Click files to select them, then press Add selected."
                    : "Click a file to choose it. Click a folder to open it.";
            footer = fit(footer, width - 20);
            footerColor = COLOR_INFO;
        }
        graphics.text(font, footer, width / 2 - font.width(footer) / 2, height - 17, footerColor, true);
    }

    private void drawPanel(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
        graphics.fill(x, y, x + w, y + h, COLOR_PANEL);
        graphics.fill(x, y, x + w, y + 1, COLOR_ACCENT);
        graphics.fill(x, y + h - 1, x + w, y + h, 0x55FFFFFF);
        graphics.fill(x, y, x + 1, y + h, 0x22FFFFFF);
        graphics.fill(x + w - 1, y, x + w, y + h, 0x22FFFFFF);
    }

    private void drawList(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        int rowsEnd = listTop + visibleRows * rowHeight;
        boolean overList = mouseX >= panelX && mouseX < panelX + panelW
                && mouseY >= listTop && mouseY < rowsEnd;

        for (int row = 0; row < visibleRows; row++) {
            int index = scroll + row;
            if (index >= entries.size()) {
                break;
            }

            FileDialogs.Entry entry = entries.get(index);
            int rowY = listTop + row * rowHeight;
            boolean isSelected = !entry.directory() && selected.contains(entry.path());
            boolean isHovered = overList && mouseY >= rowY && mouseY < rowY + rowHeight;

            if (isSelected) {
                graphics.fill(panelX + 2, rowY + 1, panelX + panelW - 2, rowY + rowHeight - 1, 0x66C24B99);
                graphics.fill(panelX + 2, rowY + 1, panelX + 5, rowY + rowHeight - 1, COLOR_TITLE);
            } else if (isHovered) {
                graphics.fill(panelX + 2, rowY + 1, panelX + panelW - 2, rowY + rowHeight - 1, 0x22FFFFFF);
            }

            String name = entry.path().getFileName().toString();
            String label = entry.directory() ? name + "/" : name;
            int color = entry.directory() ? COLOR_ACCENT : (isSelected ? 0xFFFFFFFF : COLOR_TEXT);
            graphics.text(font, fit(label, panelW - 30), panelX + 10, rowY + 6, color, false);
        }

        if (entries.isEmpty()) {
            String message = error == null
                    ? "No folders or matching files here."
                    : "Use Up to open another folder.";
            graphics.text(font, fit(message, panelW - 20), panelX + 10, listTop + 6,
                    error == null ? COLOR_TEXT_DIM : COLOR_TEXT, false);
        }

        int total = entries.size();
        if (total > visibleRows) {
            int trackX = panelX + panelW - 6;
            int trackHeight = visibleRows * rowHeight - 2;
            graphics.fill(trackX, listTop, trackX + 3, listTop + trackHeight, 0x33FFFFFF);

            int thumbHeight = Math.max(10, (int) ((float) trackHeight * visibleRows / total));
            int maxScroll = Math.max(1, total - visibleRows);
            int thumbY = listTop + (int) ((trackHeight - thumbHeight) * ((float) scroll / maxScroll));
            graphics.fill(trackX, thumbY, trackX + 3, thumbY + thumbHeight, COLOR_ACCENT);
        }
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

    // ------------------------------------------------------------------
    // Input
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x();
        double mouseY = event.y();
        if (event.button() == 0 && mouseX >= panelX && mouseX < panelX + panelW
                && mouseY >= listTop && mouseY < listTop + visibleRows * rowHeight) {
            int row = (int) ((mouseY - listTop) / rowHeight);
            int index = scroll + row;
            if (index >= 0 && index < entries.size()) {
                FileDialogs.Entry entry = entries.get(index);
                if (entry.directory()) {
                    navigate(entry.path());
                } else if (multiple) {
                    toggle(entry.path());
                    updateWidgets();
                } else {
                    finish(List.of(entry.path()));
                }
            }
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (mouseX >= panelX && mouseX < panelX + panelW
                && mouseY >= panelTop && mouseY < panelBottom) {
            int before = scroll;
            scrollBy(-(int) Math.signum(verticalAmount));
            if (before != scroll) {
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            cancel();
            return true;
        }
        if (event.key() == InputConstants.KEY_UP) {
            scrollBy(-1);
            return true;
        }
        if (event.key() == InputConstants.KEY_DOWN) {
            scrollBy(1);
            return true;
        }
        if (event.key() == InputConstants.KEY_PAGEUP) {
            scrollBy(-visibleRows);
            return true;
        }
        if (event.key() == InputConstants.KEY_PAGEDOWN) {
            scrollBy(visibleRows);
            return true;
        }
        if (event.key() == InputConstants.KEY_BACKSPACE) {
            goUp();
            return true;
        }
        return super.keyPressed(event);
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
        if (message == null || message.isBlank()) {
            return cause.getClass().getSimpleName();
        }
        return message.toLowerCase(Locale.ROOT).contains("denied") ? "permission denied." : message;
    }
}
