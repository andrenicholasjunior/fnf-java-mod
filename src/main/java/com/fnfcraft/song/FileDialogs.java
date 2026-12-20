package com.fnfcraft.song;

import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Component;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Opens the computer's own file picker for JSON and WAV files. */
public final class FileDialogs {
    private static volatile Path lastDirectory = Path.of(System.getProperty("user.home", "."));

    private FileDialogs() {
    }

    public static List<Path> open(String title, boolean multiple, boolean json, boolean wav) throws IOException {
        if (GraphicsEnvironment.isHeadless()) {
            throw new IOException("No desktop is available for the file picker.");
        }

        AtomicReference<List<Path>> chosen = new AtomicReference<>(List.of());
        AtomicReference<IOException> failure = new AtomicReference<>();

        Runnable show = () -> {
            try {
                JFileChooser chooser = new JFileChooser(lastDirectory.toFile()) {
                    @Override
                    protected JDialog createDialog(Component parent) throws HeadlessException {
                        JDialog dialog = super.createDialog(parent);
                        dialog.setAlwaysOnTop(true);
                        return dialog;
                    }
                };
                chooser.setDialogTitle(title);
                chooser.setMultiSelectionEnabled(multiple);
                chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
                chooser.setAcceptAllFileFilterUsed(false);

                List<String> extensions = new ArrayList<>();
                String description;
                if (json && wav) {
                    extensions.add("json");
                    extensions.add("wav");
                    description = "FNF charts and WAV audio (*.json, *.wav)";
                } else if (json) {
                    extensions.add("json");
                    description = "FNF chart JSON (*.json)";
                } else {
                    extensions.add("wav");
                    description = "WAV audio (*.wav)";
                }
                chooser.setFileFilter(new FileNameExtensionFilter(description, extensions.toArray(String[]::new)));

                if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) {
                    chosen.set(List.of());
                    return;
                }

                List<Path> files = new ArrayList<>();
                if (multiple) {
                    for (java.io.File file : chooser.getSelectedFiles()) {
                        files.add(file.toPath().toAbsolutePath().normalize());
                    }
                } else if (chooser.getSelectedFile() != null) {
                    files.add(chooser.getSelectedFile().toPath().toAbsolutePath().normalize());
                }

                if (!files.isEmpty()) {
                    Path parent = files.get(0).getParent();
                    if (parent != null && Files.isDirectory(parent)) {
                        lastDirectory = parent;
                    }
                }
                chosen.set(List.copyOf(files));
            } catch (RuntimeException | Error e) {
                failure.set(new IOException(describe(e), e));
            }
        };

        try {
            if (SwingUtilities.isEventDispatchThread()) {
                show.run();
            } else {
                SwingUtilities.invokeAndWait(show);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("The file picker was interrupted.", e);
        } catch (InvocationTargetException e) {
            throw new IOException(describe(e.getCause()), e.getCause());
        }

        if (failure.get() != null) {
            throw failure.get();
        }
        return chosen.get();
    }

    private static String describe(Throwable throwable) {
        if (throwable == null) {
            return "The file picker failed.";
        }
        String message = throwable.getMessage();
        return message == null || message.isBlank() ? throwable.getClass().getSimpleName() : message;
    }
}
