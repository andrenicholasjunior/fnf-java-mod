package com.fnfcraft.song;

import com.fnfcraft.chart.Chart;

import java.nio.file.Path;
import java.util.List;

/** One imported song folder: one chart JSON, one Inst WAV, and optional voice WAVs. */
public record SongEntry(
        String id,
        Path folder,
        String title,
        Path chartFile,
        Path instFile,
        List<Path> voiceFiles,
        Chart chart,
        String chartError
) {
    public SongEntry {
        voiceFiles = List.copyOf(voiceFiles);
    }

    public boolean hasChart() {
        return chart != null;
    }

    public boolean hasInst() {
        return instFile != null;
    }

    public boolean isPlayable() {
        return chart != null && instFile != null;
    }

    public int noteCount() {
        return chart == null ? 0 : chart.notes().size();
    }

    public double lengthMs() {
        return chart == null ? 0.0 : chart.endMs();
    }
}
