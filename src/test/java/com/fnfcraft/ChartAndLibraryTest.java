package com.fnfcraft;

import com.fnfcraft.chart.Chart;
import com.fnfcraft.chart.ChartFormatException;
import com.fnfcraft.chart.ChartParser;
import com.fnfcraft.song.SongEntry;
import com.fnfcraft.song.SongLibrary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChartAndLibraryTest {
    @TempDir
    Path temp;

    // ------------------------------------------------------------------
    // Chart parsing
    // ------------------------------------------------------------------

    @Test
    void psychChartUsesAbsoluteLanesAndKeepsSustain() throws Exception {
        String json = """
                {"song":{
                  "song":"Bopeebo","bpm":120,"speed":1.5,"format":"psych_v1_convert",
                  "notes":[
                    {"mustHitSection":false,"sectionNotes":[[0,6,0],[600,7,500]]},
                    {"mustHitSection":true,"sectionNotes":[[1200,2,0],[1800,3,100]]}
                  ]}}
                """;

        Chart chart = ChartParser.parse(json, "fallback.json");

        assertEquals("Bopeebo", chart.songName());
        assertEquals(120.0, chart.bpm());
        assertEquals(1.5, chart.speed());
        assertEquals(4, chart.notes().size());

        assertNote(chart.notes().get(0), 0.0, 2, false, 0.0);
        assertNote(chart.notes().get(1), 600.0, 3, false, 500.0);
        assertNote(chart.notes().get(2), 1200.0, 2, true, 0.0);
        assertNote(chart.notes().get(3), 1800.0, 3, true, 100.0);
        assertEquals(1900.0, chart.endMs());
    }

    @Test
    void legacyChartUsesMustHitSectionForPlayerSide() throws Exception {
        String json = """
                {"song":{
                  "song":"Legacy","bpm":100,"speed":1,
                  "notes":[
                    {"mustHitSection":false,"sectionNotes":[[0,0,0],[100,4,50]]},
                    {"mustHitSection":true,"sectionNotes":[[200,0,0],[300,4,0]]}
                  ]}}
                """;

        Chart chart = ChartParser.parse(json, "legacy.json");

        assertEquals(4, chart.notes().size());
        assertNote(chart.notes().get(0), 0.0, 0, false, 0.0);
        assertNote(chart.notes().get(1), 100.0, 0, true, 50.0);
        assertNote(chart.notes().get(2), 200.0, 0, true, 0.0);
        assertNote(chart.notes().get(3), 300.0, 0, false, 0.0);
    }

    @Test
    void brokenChartsGiveReadableErrors() {
        ChartFormatException noNotes = assertThrows(ChartFormatException.class,
                () -> ChartParser.parse("{\"song\":{\"song\":\"Empty\"}}", "empty.json"));
        assertTrue(noNotes.getMessage().contains("notes"));

        ChartFormatException badJson = assertThrows(ChartFormatException.class,
                () -> ChartParser.parse("{not json", "bad.json"));
        assertTrue(badJson.getMessage().toLowerCase().contains("not valid json"));
    }

    // ------------------------------------------------------------------
    // Importing, replacing, deleting
    // ------------------------------------------------------------------

    @Test
    void importsMultipleChartsPairsInstAndCopiesVoices() throws Exception {
        Path input = Files.createDirectories(temp.resolve("input"));
        Path easy = writeChart(input.resolve("bopeebo-easy.json"), "Bopeebo", 1000.0);
        Path hard = writeChart(input.resolve("bopeebo-hard.json"), "Bopeebo", 1500.0);
        Path songWav = writeWav(input.resolve("Bopeebo.wav"), 1);
        Path unusedInst = writeWav(input.resolve("Inst.wav"), 2);
        Path voices = writeWav(input.resolve("Voices.wav"), 3);

        SongLibrary library = new SongLibrary(temp.resolve("library"));
        List<SongEntry> added = library.importFiles(List.of(easy, hard, songWav, unusedInst, voices));

        assertEquals(2, added.size());
        SongEntry easyEntry = added.get(0);
        SongEntry hardEntry = added.get(1);
        assertEquals("Bopeebo (Easy)", easyEntry.title());
        assertEquals("Bopeebo (Hard)", hardEntry.title());
        assertTrue(easyEntry.isPlayable());
        assertTrue(hardEntry.isPlayable());
        assertEquals(1, easyEntry.noteCount());

        // Both charts match Bopeebo.wav by name, even though Inst.wav was also selected.
        assertArrayEquals(Files.readAllBytes(songWav), Files.readAllBytes(easyEntry.instFile()));
        assertArrayEquals(Files.readAllBytes(songWav), Files.readAllBytes(hardEntry.instFile()));
        assertEquals(1, easyEntry.voiceFiles().size());
        assertArrayEquals(Files.readAllBytes(voices), Files.readAllBytes(easyEntry.voiceFiles().get(0)));

        SongLibrary reopened = new SongLibrary(temp.resolve("library"));
        assertEquals(2, reopened.songs().size());
        assertNotNull(reopened.findById(easyEntry.id()));
        assertNotNull(reopened.findById(hardEntry.id()));
    }

    @Test
    void chartOnlyImportCanGetInstLater() throws Exception {
        Path input = Files.createDirectories(temp.resolve("input"));
        Path chart = writeChart(input.resolve("tutorial.json"), "Tutorial", 800.0);
        Path inst = writeWav(input.resolve("Inst.wav"), 4);

        SongLibrary library = new SongLibrary(temp.resolve("library"));
        List<SongEntry> added = library.importFiles(List.of(chart));

        assertEquals(1, added.size());
        SongEntry entry = added.get(0);
        assertEquals("Tutorial", entry.title());
        assertTrue(entry.hasChart());
        assertFalse(entry.hasInst());
        assertFalse(entry.isPlayable());

        SongEntry updated = library.attachInst(entry, inst);

        assertEquals(entry.id(), updated.id());
        assertTrue(updated.isPlayable());
        assertArrayEquals(Files.readAllBytes(inst), Files.readAllBytes(updated.instFile()));
    }

    @Test
    void attachedFilesAndDeleteChangeOnlyTheImportedCopy() throws Exception {
        Path input = Files.createDirectories(temp.resolve("input"));
        Path chart = writeChart(input.resolve("song-easy.json"), "Old Name", 1000.0);
        Path inst = writeWav(input.resolve("Inst.wav"), 5);
        Path voiceA = writeWav(input.resolve("Voices-Player.wav"), 6);
        Path voiceB = writeWav(input.resolve("Voices-Opponent.wav"), 7);

        SongLibrary library = new SongLibrary(temp.resolve("library"));
        SongEntry entry = library.importFiles(List.of(chart, inst, voiceA, voiceB)).get(0);
        assertEquals(2, entry.voiceFiles().size());

        // Replace chart: title comes from the new chart and its difficulty suffix.
        Path newChart = writeChart(input.resolve("fresh-hard.json"), "Fresh", 2000.0);
        SongEntry afterChart = library.attachChart(entry, newChart);
        assertEquals(entry.id(), afterChart.id());
        assertEquals("Fresh (Hard)", afterChart.title());
        assertEquals(2000.0, afterChart.chart().notes().get(0).timeMs());

        // Replace Inst and voices. Old voice files must be removed, not added to.
        Path newInst = writeWav(input.resolve("new-inst.wav"), 8);
        SongEntry afterInst = library.attachInst(afterChart, newInst);
        assertArrayEquals(Files.readAllBytes(newInst), Files.readAllBytes(afterInst.instFile()));

        Path newVoice = writeWav(input.resolve("new-voice.wav"), 9);
        SongEntry afterVoices = library.attachVoices(afterInst, List.of(newVoice));
        assertEquals(1, afterVoices.voiceFiles().size());
        assertArrayEquals(Files.readAllBytes(newVoice), Files.readAllBytes(afterVoices.voiceFiles().get(0)));

        // Delete removes the imported copy only.
        library.delete(afterVoices);
        assertTrue(library.songs().isEmpty());
        assertTrue(Files.isRegularFile(chart));
        assertTrue(Files.isRegularFile(inst));
        assertTrue(Files.isRegularFile(newChart));
        assertTrue(Files.isRegularFile(newVoice));
    }

    @Test
    void importRejectsFilesWithoutAJsonOrWithBadAudio() throws Exception {
        Path input = Files.createDirectories(temp.resolve("input"));
        Path wav = writeWav(input.resolve("Inst.wav"), 10);
        Path badJson = Files.writeString(input.resolve("bad.json"), "{\"song\":{}}", StandardCharsets.UTF_8);
        Path badWav = Files.writeString(input.resolve("broken.wav"), "not audio", StandardCharsets.UTF_8);
        Path chart = writeChart(input.resolve("ok.json"), "Okay", 500.0);

        SongLibrary library = new SongLibrary(temp.resolve("library"));

        assertThrows(Exception.class, () -> library.importFiles(List.of(wav)));
        assertThrows(Exception.class, () -> library.importFiles(List.of(badJson, wav)));
        assertThrows(Exception.class, () -> library.importFiles(List.of(chart, badWav)));
        assertTrue(library.songs().isEmpty(), "A failed import must not leave a song behind");
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static void assertNote(Chart.Note note, double timeMs, int lane, boolean player, double sustainMs) {
        assertEquals(timeMs, note.timeMs());
        assertEquals(lane, note.lane());
        assertEquals(player, note.player());
        assertEquals(sustainMs, note.sustainMs());
    }

    private static Path writeChart(Path path, String songName, double playerNoteMs) throws IOException {
        String json = """
                {"song":{
                  "song":"%s","bpm":100,"speed":1,"format":"psych_v1_convert",
                  "notes":[{"mustHitSection":true,"sectionNotes":[[%s,0,0]]}]
                }}
                """.formatted(songName, playerNoteMs);
        Files.writeString(path, json, StandardCharsets.UTF_8);
        return path;
    }

    /** Writes a short, valid PCM WAV. marker makes each file's bytes different. */
    private static Path writeWav(Path path, int marker) throws IOException {
        int sampleRate = 8000;
        byte[] samples = new byte[sampleRate / 10];
        Arrays.fill(samples, (byte) (marker * 7));
        AudioFormat format = new AudioFormat(sampleRate, 8, 1, true, false);
        try (AudioInputStream stream = new AudioInputStream(
                new ByteArrayInputStream(samples), format, samples.length)) {
            AudioSystem.write(stream, AudioFileFormat.Type.WAVE, path.toFile());
        }
        return path;
    }
}
