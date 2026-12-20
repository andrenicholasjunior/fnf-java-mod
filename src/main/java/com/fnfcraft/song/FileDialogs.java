package com.fnfcraft.song;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Lists folders and chart/audio files for the in-game file picker. It does not
 * use the desktop file picker, so it also works when AWT reports a headless
 * environment (for example on Wayland or inside a sandbox).
 */
public final class FileDialogs {
    private static volatile Path lastDirectory = defaultDirectory();

    /** One row in the file picker: a folder or a matching file. */
    public record Entry(Path path, boolean directory) {
    }

    private FileDialogs() {
    }

    private static Path defaultDirectory() {
        String home = System.getProperty("user.home", ".");
        Path path = Path.of(home).toAbsolutePath().normalize();
        if (Files.isDirectory(path)) {
            return path;
        }
        return Path.of(".").toAbsolutePath().normalize();
    }

    public static Path startDirectory() {
        Path dir = lastDirectory;
        if (dir != null && Files.isDirectory(dir)) {
            return dir;
        }
        return defaultDirectory();
    }

    public static void rememberDirectory(Path directory) {
        if (directory != null && Files.isDirectory(directory)) {
            lastDirectory = directory.toAbsolutePath().normalize();
        }
    }

    /** Lists subfolders and matching files, folders first, sorted by name. */
    public static List<Entry> list(Path directory, boolean json, boolean audio) throws IOException {
        List<Entry> entries = new ArrayList<>();
        try (Stream<Path> stream = Files.list(directory)) {
            for (Path path : (Iterable<Path>) stream::iterator) {
                Path fileName = path.getFileName();
                String name = fileName == null ? "" : fileName.toString();
                if (name.isEmpty() || name.startsWith(".")) {
                    continue;
                }
                if (Files.isDirectory(path)) {
                    entries.add(new Entry(path, true));
                    continue;
                }
                if (!Files.isRegularFile(path)) {
                    continue;
                }
                String lower = name.toLowerCase(Locale.ROOT);
                boolean matches = (json && lower.endsWith(".json"))
                        || (audio && (lower.endsWith(".wav") || lower.endsWith(".ogg")));
                if (matches) {
                    entries.add(new Entry(path, false));
                }
            }
        }
        entries.sort(Comparator
                .comparing((Entry entry) -> !entry.directory())
                .thenComparing(entry -> entry.path().getFileName().toString().toLowerCase(Locale.ROOT)));
        return entries;
    }
}
