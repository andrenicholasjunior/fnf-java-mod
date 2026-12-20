package com.fnfcraft.chart;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Reads Friday Night Funkin' chart JSON files (legacy and Psych formats).
 *
 * <p>Each note is [timeMs, rawLane, sustainMs?]. Raw lanes 0-3 and 4-7 are the
 * two sides. Legacy charts choose which side is the player with
 * {@code mustHitSection}. Psych charts store the player in lanes 0-3 directly.</p>
 */
public final class ChartParser {
    private static final int LANE_COUNT = 4;

    private ChartParser() {
    }

    public static Chart parse(Path file) throws IOException, ChartFormatException {
        String json = Files.readString(file, StandardCharsets.UTF_8);
        try {
            return parse(json, file.getFileName().toString());
        } catch (ChartFormatException e) {
            throw new ChartFormatException(file.getFileName() + ": " + e.getMessage());
        }
    }

    public static Chart parse(String json, String fallbackName) throws ChartFormatException {
        final JsonElement rootElement;
        try {
            rootElement = JsonParser.parseString(json);
        } catch (JsonParseException e) {
            throw new ChartFormatException("This is not valid JSON.");
        }

        if (!rootElement.isJsonObject()) {
            throw new ChartFormatException("The chart must be a JSON object.");
        }

        JsonObject root = rootElement.getAsJsonObject();
        JsonObject song;
        if (root.has("song")) {
            JsonElement songElement = root.get("song");
            if (!songElement.isJsonObject()) {
                throw new ChartFormatException("\"song\" must be a JSON object.");
            }
            song = songElement.getAsJsonObject();
        } else if (root.has("notes")) {
            // Some tools export the song object without the outer wrapper.
            song = root;
        } else {
            throw new ChartFormatException("The chart has no \"song\" object.");
        }

        JsonElement notesElement = song.get("notes");
        if (notesElement == null || !notesElement.isJsonArray()) {
            throw new ChartFormatException("The chart has no \"notes\" section list.");
        }

        String songName = readString(song, "song", fallbackName);
        double bpm = readPositiveNumber(song, "bpm", 100.0, "bpm");
        double speed = readPositiveNumber(song, "speed", 1.0, "speed");
        String format = readOptionalString(song, "format");
        boolean directLanes = format != null && format.toLowerCase(Locale.ROOT).startsWith("psych");

        List<Chart.Note> notes = new ArrayList<>();
        double endMs = 0.0;

        for (JsonElement sectionElement : notesElement.getAsJsonArray()) {
            if (!sectionElement.isJsonObject()) {
                continue;
            }
            JsonObject section = sectionElement.getAsJsonObject();
            boolean mustHitSection = readBoolean(section, "mustHitSection", false);

            JsonElement sectionNotesElement = section.get("sectionNotes");
            if (sectionNotesElement == null || !sectionNotesElement.isJsonArray()) {
                continue;
            }

            for (JsonElement noteElement : sectionNotesElement.getAsJsonArray()) {
                if (!noteElement.isJsonArray()) {
                    continue;
                }
                JsonArray rawNote = noteElement.getAsJsonArray();
                if (rawNote.size() < 2 || !isNumber(rawNote.get(0)) || !isNumber(rawNote.get(1))) {
                    continue;
                }

                double timeMs = rawNote.get(0).getAsDouble();
                int rawLane = (int) rawNote.get(1).getAsDouble();
                double sustainMs = 0.0;
                if (rawNote.size() >= 3 && isNumber(rawNote.get(2))) {
                    sustainMs = Math.max(0.0, rawNote.get(2).getAsDouble());
                }

                if (!Double.isFinite(timeMs) || timeMs < 0.0 || rawLane < 0 || rawLane >= LANE_COUNT * 2) {
                    continue;
                }
                if (!Double.isFinite(sustainMs)) {
                    sustainMs = 0.0;
                }

                boolean upperHalf = rawLane >= LANE_COUNT;
                int lane = rawLane % LANE_COUNT;
                boolean player;
                if (directLanes) {
                    player = !upperHalf;
                } else {
                    // Legacy layout: the section owner sits in lanes 0-3 and the
                    // other side sits in lanes 4-7.
                    player = mustHitSection != upperHalf;
                }

                notes.add(new Chart.Note(timeMs, lane, player, sustainMs));
                endMs = Math.max(endMs, timeMs + sustainMs);
            }
        }

        notes.sort(Comparator.comparingDouble(Chart.Note::timeMs));
        return new Chart(songName.trim().isEmpty() ? fallbackName : songName.trim(),
                bpm, speed, format, notes, endMs);
    }

    private static boolean isNumber(JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
    }

    private static double readPositiveNumber(JsonObject object, String key, double fallback, String label)
            throws ChartFormatException {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        if (!isNumber(element)) {
            throw new ChartFormatException("\"" + label + "\" must be a number.");
        }
        double value = element.getAsDouble();
        return Double.isFinite(value) && value > 0.0 ? value : fallback;
    }

    private static boolean readBoolean(JsonObject object, String key, boolean fallback) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            return fallback;
        }
        return element.getAsBoolean();
    }

    private static String readString(JsonObject object, String key, String fallback) {
        String value = readOptionalString(object, key);
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private static String readOptionalString(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            return null;
        }
        return element.getAsString();
    }
}
