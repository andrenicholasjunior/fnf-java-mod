package com.fnfcraft.chart;

import java.util.List;

/** A parsed FNF chart. Note times are milliseconds from the start of the song. */
public record Chart(
        String songName,
        double bpm,
        double speed,
        String format,
        List<Note> notes,
        double endMs
) {
    public Chart {
        notes = List.copyOf(notes);
    }

    public boolean usesDirectLanes() {
        return format != null && format.toLowerCase(java.util.Locale.ROOT).startsWith("psych");
    }

    public long noteCount() {
        return notes.size();
    }

    public record Note(double timeMs, int lane, boolean player, double sustainMs) {
    }
}
