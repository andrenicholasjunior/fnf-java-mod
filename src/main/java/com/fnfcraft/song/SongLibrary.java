package com.fnfcraft.song;

import com.fnfcraft.chart.Chart;
import com.fnfcraft.chart.ChartFormatException;
import com.fnfcraft.chart.ChartParser;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Stores imported songs as plain files under the game's config folder:
 *
 * <pre>
 * config/fnfcraft/songs/&lt;id&gt;/chart.json
 * config/fnfcraft/songs/&lt;id&gt;/inst.wav or inst.ogg
 * config/fnfcraft/songs/&lt;id&gt;/voice-1.wav or voice-1.ogg ...
 * config/fnfcraft/songs/&lt;id&gt;/meta.json
 * </pre>
 *
 * The original files the player picks are only read; they are never moved or
 * changed. Deleting a song deletes only its copy in this folder.
 */
public final class SongLibrary {
    private static final Logger LOGGER = LoggerFactory.getLogger("fnfcraft");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Pattern DIFFICULTY = Pattern.compile("(?i)[-_ ](easy|normal|hard|erect|nightmare)$");
    private static final Pattern NON_SLUG = Pattern.compile("[^a-z0-9]+");

    private final Path root;
    private final List<SongEntry> songs = new ArrayList<>();

    public SongLibrary(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        Files.createDirectories(this.root);
        reload();
    }

    public Path root() {
        return root;
    }

    public List<SongEntry> songs() {
        return Collections.unmodifiableList(songs);
    }

    /** Re-reads the song folders. Bad folders are skipped and logged. */
    public void reload() {
        songs.clear();
        if (!Files.isDirectory(root)) {
            return;
        }

        List<Path> folders = new ArrayList<>();
        try (Stream<Path> stream = Files.list(root)) {
            stream.filter(Files::isDirectory).forEach(folders::add);
        } catch (IOException e) {
            LOGGER.warn("Could not list the FNF song folder {}", root, e);
            return;
        }

        for (Path folder : folders) {
            try {
                SongEntry entry = loadFolder(folder);
                if (entry != null) {
                    songs.add(entry);
                }
            } catch (IOException e) {
                LOGGER.warn("Could not read the FNF song folder {}", folder, e);
            }
        }

        songs.sort(Comparator.comparing(SongEntry::title, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(SongEntry::id));
    }

    public SongEntry findById(String id) {
        for (SongEntry entry : songs) {
            if (entry.id().equals(id)) {
                return entry;
            }
        }
        return null;
    }

    /**
     * Imports the selected files as new song entries. Every JSON becomes one
     * song. WAV and OGG files whose names contain "voice" become voice tracks,
     * and the other audio files become the Inst audio. An audio file with a
     * matching song name is paired with that JSON; otherwise the first Inst
     * audio file is shared.
     */
    public List<SongEntry> importFiles(List<Path> files) throws ImportException {
        if (files == null || files.isEmpty()) {
            throw new ImportException("No files were selected.");
        }

        List<Path> jsons = new ArrayList<>();
        List<Path> wavs = new ArrayList<>();
        for (Path file : files) {
            if (file == null || !Files.isRegularFile(file)) {
                throw new ImportException("File not found: " + (file == null ? "?" : file.getFileName()));
            }
            String lower = file.getFileName().toString().toLowerCase(Locale.ROOT);
            if (lower.endsWith(".json")) {
                jsons.add(file);
            } else if (lower.endsWith(".wav") || lower.endsWith(".ogg")) {
                wavs.add(file);
            } else {
                throw new ImportException("Unsupported file type: " + file.getFileName() + ". Use .json, .wav or .ogg files.");
            }
        }

        if (jsons.isEmpty()) {
            throw new ImportException("Select at least one chart JSON file (.json).");
        }

        // Validate everything before writing anything.
        List<ParsedJson> parsed = new ArrayList<>();
        for (Path json : jsons) {
            parsed.add(parseForImport(json));
        }
        for (Path wav : wavs) {
            validateAudio(wav);
        }

        List<Path> instPool = new ArrayList<>();
        List<Path> voices = new ArrayList<>();
        for (Path wav : wavs) {
            if (isVoiceFile(wav)) {
                voices.add(wav);
            } else {
                instPool.add(wav);
            }
        }
        // A single file with a "voice" name is still better than no audio at all.
        if (instPool.isEmpty() && !voices.isEmpty()) {
            instPool.add(voices.remove(0));
        }

        Map<Integer, Path> specificInst = new HashMap<>();
        Set<Path> matchedInst = new HashSet<>();
        for (int i = 0; i < parsed.size(); i++) {
            ParsedJson item = parsed.get(i);
            Path match = findSpecificInst(item, instPool);
            if (match != null) {
                specificInst.put(i, match);
                matchedInst.add(match);
            }
        }

        List<Path> createdFolders = new ArrayList<>();
        List<String> createdIds = new ArrayList<>();

        try {
            for (int i = 0; i < parsed.size(); i++) {
                ParsedJson item = parsed.get(i);
                Path inst = specificInst.get(i);
                if (inst == null) {
                    for (Path candidate : instPool) {
                        if (!matchedInst.contains(candidate)) {
                            inst = candidate;
                            break;
                        }
                    }
                    if (inst == null && !instPool.isEmpty()) {
                        inst = instPool.get(0);
                    }
                }

                String id = createUniqueFolder(item.slug());
                Path folder = root.resolve(id);
                createdFolders.add(folder);
                createdIds.add(id);

                copyInto(item.file(), folder.resolve("chart.json"));
                if (inst != null) {
                    copyInto(inst, folder.resolve("inst." + audioExtension(inst)));
                }
                for (int voiceIndex = 0; voiceIndex < voices.size(); voiceIndex++) {
                    Path voice = voices.get(voiceIndex);
                    copyInto(voice, folder.resolve("voice-" + (voiceIndex + 1) + "." + audioExtension(voice)));
                }
                writeMeta(folder, item.title());
            }
        } catch (IOException e) {
            for (int i = createdFolders.size() - 1; i >= 0; i--) {
                try {
                    deleteRecursively(createdFolders.get(i));
                } catch (IOException ignored) {
                    // Best-effort cleanup of a partial import.
                }
            }
            throw new ImportException("Could not copy the song files: " + shortMessage(e));
        }

        reload();
        List<SongEntry> added = new ArrayList<>();
        for (String id : createdIds) {
            SongEntry entry = findById(id);
            if (entry != null) {
                added.add(entry);
            }
        }
        return added;
    }

    /** Replaces the chart JSON of a song and updates its title from the chart. */
    public SongEntry attachChart(SongEntry entry, Path json) throws ImportException {
        if (json == null || !Files.isRegularFile(json)) {
            throw new ImportException("Chart file not found.");
        }
        if (!json.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")) {
            throw new ImportException("Select a chart JSON file (.json).");
        }

        ParsedJson parsed = parseForImport(json);
        Path folder = folderFor(entry);
        try {
            Files.createDirectories(folder);
            copyInto(json, folder.resolve("chart.json"));
            writeMeta(folder, parsed.title());
        } catch (IOException e) {
            throw new ImportException("Could not copy the chart: " + shortMessage(e));
        }

        reload();
        return requireReloaded(entry.id());
    }

    /** Sets or replaces the Inst audio file (WAV or OGG) of a song. */
    public SongEntry attachInst(SongEntry entry, Path audio) throws ImportException {
        validateAudioFile(audio);
        Path folder = folderFor(entry);
        try {
            Files.createDirectories(folder);
            deleteInstFiles(folder);
            copyInto(audio, folder.resolve("inst." + audioExtension(audio)));
        } catch (IOException e) {
            throw new ImportException("Could not copy the audio file: " + shortMessage(e));
        }

        reload();
        return requireReloaded(entry.id());
    }

    /** Replaces all voice tracks of a song with the selected audio files (WAV or OGG). */
    public SongEntry attachVoices(SongEntry entry, List<Path> audios) throws ImportException {
        if (audios == null || audios.isEmpty()) {
            throw new ImportException("Select at least one voice audio file.");
        }
        for (Path audio : audios) {
            validateAudioFile(audio);
        }

        Path folder = folderFor(entry);
        try {
            Files.createDirectories(folder);
            try (Stream<Path> stream = Files.list(folder)) {
                List<Path> oldVoices = stream
                        .filter(Files::isRegularFile)
                        .filter(path -> isAudio(path) && !isInstFile(path))
                        .toList();
                for (Path oldVoice : oldVoices) {
                    Files.deleteIfExists(oldVoice);
                }
            }
            for (int i = 0; i < audios.size(); i++) {
                Path audio = audios.get(i);
                copyInto(audio, folder.resolve("voice-" + (i + 1) + "." + audioExtension(audio)));
            }
        } catch (IOException e) {
            throw new ImportException("Could not copy the voice files: " + shortMessage(e));
        }

        reload();
        return requireReloaded(entry.id());
    }

    /** Deletes one imported copy. The original files the player picked are not touched. */
    public void delete(SongEntry entry) throws ImportException {
        Path folder = folderFor(entry);
        try {
            deleteRecursively(folder);
        } catch (IOException e) {
            throw new ImportException("Could not delete the song: " + shortMessage(e));
        }
        reload();
    }

    // ------------------------------------------------------------------
    // Loading
    // ------------------------------------------------------------------

    private SongEntry loadFolder(Path folder) throws IOException {
        String id = folder.getFileName().toString();
        Path chartFile = findChartFile(folder);
        Path instFile = null;
        if (Files.isRegularFile(folder.resolve("inst.wav"))) {
            instFile = folder.resolve("inst.wav");
        } else if (Files.isRegularFile(folder.resolve("inst.ogg"))) {
            instFile = folder.resolve("inst.ogg");
        }

        List<Path> voices = new ArrayList<>();
        try (Stream<Path> stream = Files.list(folder)) {
            stream.filter(Files::isRegularFile)
                    .filter(SongLibrary::isAudio)
                    .filter(path -> !isInstFile(path))
                    .sorted()
                    .forEach(voices::add);
        }

        Chart chart = null;
        String chartError = null;
        if (chartFile != null) {
            try {
                chart = ChartParser.parse(chartFile);
            } catch (ChartFormatException | IOException e) {
                chartError = e.getMessage();
            }
        }

        String title = readMetaTitle(folder);
        if (title == null || title.isBlank()) {
            title = chart != null ? chart.songName() : id;
        }

        return new SongEntry(id, folder, title, chartFile, instFile, voices, chart, chartError);
    }

    private static Path findChartFile(Path folder) throws IOException {
        Path canonical = folder.resolve("chart.json");
        if (Files.isRegularFile(canonical)) {
            return canonical;
        }

        try (Stream<Path> stream = Files.list(folder)) {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        return name.endsWith(".json") && !name.equals("meta.json");
                    })
                    .sorted()
                    .findFirst()
                    .orElse(null);
        }
    }

    private static String readMetaTitle(Path folder) {
        Path meta = folder.resolve("meta.json");
        if (!Files.isRegularFile(meta)) {
            return null;
        }
        try {
            JsonElement element = JsonParser.parseString(Files.readString(meta, StandardCharsets.UTF_8));
            if (element.isJsonObject()) {
                JsonObject object = element.getAsJsonObject();
                JsonElement title = object.get("title");
                if (title != null && title.isJsonPrimitive() && title.getAsJsonPrimitive().isString()) {
                    return title.getAsString();
                }
            }
        } catch (Exception ignored) {
            // A broken meta.json only loses the display title.
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Import helpers
    // ------------------------------------------------------------------

    private static ParsedJson parseForImport(Path json) throws ImportException {
        final Chart chart;
        try {
            chart = ChartParser.parse(json);
        } catch (ChartFormatException e) {
            throw new ImportException(e.getMessage());
        } catch (IOException e) {
            throw new ImportException(json.getFileName() + ": " + shortMessage(e));
        }

        String base = stripExtension(json.getFileName().toString());
        String difficulty = null;
        String core = base;
        Matcher matcher = DIFFICULTY.matcher(base);
        if (matcher.find()) {
            difficulty = matcher.group(1).toLowerCase(Locale.ROOT);
            core = base.substring(0, matcher.start());
        }
        if (core.isBlank()) {
            core = base;
        }

        String title = chart.songName();
        if (title.isBlank()) {
            title = core;
        }
        if (difficulty != null && !title.toLowerCase(Locale.ROOT).contains(difficulty)) {
            title = title + " (" + Character.toUpperCase(difficulty.charAt(0)) + difficulty.substring(1) + ")";
        }

        String slugSource = core + (difficulty == null ? "" : "-" + difficulty);
        String slug = slugify(slugSource);
        if (slug.length() > 48) {
            slug = slug.substring(0, 48);
        }

        return new ParsedJson(json, chart, core, difficulty, title, slug);
    }

    private static boolean isVoiceFile(Path wav) {
        String base = stripExtension(wav.getFileName().toString()).toLowerCase(Locale.ROOT);
        for (String token : base.split("[^a-z0-9]+")) {
            if (token.startsWith("voice") || token.startsWith("vocal")) {
                return true;
            }
        }
        return false;
    }

    private static Path findSpecificInst(ParsedJson item, List<Path> instPool) {
        String core = onlyAlphaNumeric(item.core());
        if (core.isEmpty()) {
            return null;
        }
        String withDifficulty = item.difficulty() == null ? core : core + onlyAlphaNumeric(item.difficulty());

        for (Path candidate : instPool) {
            String name = wavMatchName(candidate);
            if (name.isEmpty()) {
                continue;
            }
            if (name.equals(core) || name.equals(withDifficulty)) {
                return candidate;
            }
        }
        return null;
    }

    private static String wavMatchName(Path wav) {
        List<String> tokens = new ArrayList<>();
        String base = stripExtension(wav.getFileName().toString()).toLowerCase(Locale.ROOT);
        for (String token : base.split("[^a-z0-9]+")) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.equals("inst") || token.equals("instrumental") || token.equals("music")
                    || token.equals("song") || token.equals("track") || token.equals("audio")
                    || token.equals("backing")) {
                continue;
            }
            tokens.add(token);
        }
        return String.join("", tokens);
    }

    private static String onlyAlphaNumeric(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String slugify(String value) {
        String slug = NON_SLUG.matcher(value.toLowerCase(Locale.ROOT)).replaceAll("-");
        slug = slug.replaceAll("^-+", "").replaceAll("-+$", "");
        return slug.isEmpty() ? "song" : slug;
    }

    private String createUniqueFolder(String slug) throws IOException {
        for (int suffix = 1; suffix < 10_000; suffix++) {
            String id = suffix == 1 ? slug : slug + "-" + suffix;
            Path folder = root.resolve(id);
            if (!Files.exists(folder)) {
                Files.createDirectory(folder);
                return id;
            }
        }
        throw new IOException("Could not make a new song folder.");
    }

    private static void validateAudioFile(Path audio) throws ImportException {
        if (audio == null || !Files.isRegularFile(audio)) {
            throw new ImportException("Audio file not found.");
        }
        if (!isAudio(audio)) {
            throw new ImportException("Select a WAV or OGG audio file (.wav, .ogg).");
        }
        validateAudio(audio);
    }

    private static void validateAudio(Path audio) throws ImportException {
        if (isWav(audio)) {
            validateWav(audio);
        } else {
            validateOgg(audio);
        }
    }

    private static void validateWav(Path wav) throws ImportException {
        try (AudioInputStream ignored = AudioSystem.getAudioInputStream(wav.toFile())) {
            // Opening the stream is enough to check the WAV header and format.
        } catch (Exception e) {
            throw new ImportException(wav.getFileName() + " is not a WAV file that the audio player can read. Use PCM WAV.");
        }
    }

    private static void validateOgg(Path ogg) throws ImportException {
        try {
            byte[] head = new byte[4];
            try (var in = Files.newInputStream(ogg)) {
                if (in.read(head) != 4) {
                    throw new ImportException(ogg.getFileName() + " is not a valid OGG file.");
                }
            }
            if (head[0] != 'O' || head[1] != 'g' || head[2] != 'g' || head[3] != 'S') {
                throw new ImportException(ogg.getFileName() + " is not a valid OGG file.");
            }
        } catch (IOException e) {
            throw new ImportException(ogg.getFileName() + ": " + shortMessage(e));
        }
    }

    private static void deleteInstFiles(Path folder) throws IOException {
        Files.deleteIfExists(folder.resolve("inst.wav"));
        Files.deleteIfExists(folder.resolve("inst.ogg"));
    }

    private static boolean isWav(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".wav");
    }

    private static boolean isOgg(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ogg");
    }

    private static boolean isAudio(Path path) {
        return isWav(path) || isOgg(path);
    }

    private static boolean isInstFile(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.equals("inst.wav") || name.equals("inst.ogg");
    }

    private static String audioExtension(Path path) {
        return isOgg(path) ? "ogg" : "wav";
    }

    private static void copyInto(Path source, Path destination) throws IOException {
        if (Files.exists(destination) && Files.isSameFile(source, destination)) {
            return;
        }
        Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void writeMeta(Path folder, String title) throws IOException {
        Map<String, String> meta = new HashMap<>();
        meta.put("title", title);
        Files.writeString(folder.resolve("meta.json"), GSON.toJson(meta), StandardCharsets.UTF_8);
    }

    private Path folderFor(SongEntry entry) throws ImportException {
        Path folder = root.resolve(entry.id()).normalize();
        if (!folder.startsWith(root) || folder.equals(root)) {
            throw new ImportException("Invalid song folder.");
        }
        return folder;
    }

    private SongEntry requireReloaded(String id) throws ImportException {
        SongEntry entry = findById(id);
        if (entry == null) {
            throw new ImportException("The song folder could not be reloaded.");
        }
        return entry;
    }

    private static void deleteRecursively(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(folder)) {
            List<Path> paths = stream.sorted(Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static String shortMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private record ParsedJson(Path file, Chart chart, String core, String difficulty, String title, String slug) {
    }
}
