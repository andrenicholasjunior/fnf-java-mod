package com.fnfcraft.play;

import com.fnfcraft.chart.Chart;
import com.fnfcraft.song.SongEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Plays a song with Java Sound and keeps the note state.
 *
 * <p>Inst and voice WAV files start together. The song clock is the same clock
 * for the audio and the notes, so they stay in step. Opponent notes are hit
 * automatically; player notes are hit by lane presses. Hold tails are drawn,
 * but only the note head is judged.</p>
 */
public final class PlaybackController {
    private static final Logger LOGGER = LoggerFactory.getLogger("fnfcraft");
    public static final double HIT_WINDOW_MS = 160.0;
    private static final double GLOW_DECAY_PER_SECOND = 7.0;
    private static final double END_PADDING_MS = 600.0;

    private final String songName;
    private final Chart chart;
    private final List<RuntimeNote> notes;
    private final List<RuntimeNote> playerNotes;
    private final List<RuntimeNote> opponentNotes;

    private final float[][] hitGlow = new float[2][4];
    private final float[][] missGlow = new float[2][4];
    private final boolean[] held = new boolean[4];

    private List<Clip> clips = new ArrayList<>();
    private long startNanos;
    private final double durationMs;
    private int playerCursor;
    private int opponentCursor;
    private boolean active = true;

    public PlaybackController(SongEntry entry) throws PlaybackException {
        if (!entry.isPlayable()) {
            throw new PlaybackException("This song needs both a chart JSON and an Inst WAV.");
        }

        this.songName = entry.title();
        this.chart = entry.chart();

        List<RuntimeNote> all = new ArrayList<>();
        for (Chart.Note note : chart.notes()) {
            all.add(new RuntimeNote(note.timeMs(), note.lane(), note.player(), note.sustainMs()));
        }
        all.sort(Comparator.comparingDouble(RuntimeNote::timeMs));
        this.notes = Collections.unmodifiableList(all);

        List<RuntimeNote> player = new ArrayList<>();
        List<RuntimeNote> opponent = new ArrayList<>();
        for (RuntimeNote note : this.notes) {
            if (note.player()) {
                player.add(note);
            } else {
                opponent.add(note);
            }
        }
        this.playerNotes = Collections.unmodifiableList(player);
        this.opponentNotes = Collections.unmodifiableList(opponent);

        List<Clip> loaded = new ArrayList<>();
        final Clip inst;
        try {
            inst = openClip(entry.instFile());
            loaded.add(inst);
        } catch (Exception e) {
            throw new PlaybackException("Could not open Inst WAV: " + describe(e));
        }

        for (Path voice : entry.voiceFiles()) {
            try {
                loaded.add(openClip(voice));
            } catch (Exception e) {
                // Voice tracks are optional. A bad one must not stop the Inst.
                LOGGER.warn("Skipping voice track {} for {}: {}", voice.getFileName(), songName, describe(e));
            }
        }

        double instMs = inst.getMicrosecondLength() / 1000.0;
        if (!Double.isFinite(instMs) || instMs < 0.0) {
            instMs = 0.0;
        }
        this.durationMs = Math.max(chart.endMs(), instMs) + END_PADDING_MS;

        try {
            for (Clip clip : loaded) {
                clip.start();
            }
        } catch (RuntimeException e) {
            for (Clip clip : loaded) {
                closeQuietly(clip);
            }
            throw new PlaybackException("Could not start the audio: " + describe(e));
        }

        this.clips = loaded;
        this.startNanos = System.nanoTime();
    }

    public String songName() {
        return songName;
    }

    public Chart chart() {
        return chart;
    }

    public List<RuntimeNote> notes() {
        return notes;
    }

    public List<RuntimeNote> playerNotes() {
        return playerNotes;
    }

    public List<RuntimeNote> opponentNotes() {
        return opponentNotes;
    }

    public boolean isActive() {
        return active;
    }

    public double durationMs() {
        return durationMs;
    }

    public double elapsedMs() {
        return (System.nanoTime() - startNanos) / 1_000_000.0;
    }

    public void setHeld(int lane, boolean down) {
        if (lane >= 0 && lane < held.length) {
            held[lane] = down;
        }
    }

    public boolean isHeld(int lane) {
        return lane >= 0 && lane < held.length && held[lane];
    }

    /** 1.0 right after a hit, fading to 0.0. Side 0 is the opponent, side 1 is the player. */
    public float hitGlow(boolean playerSide, int lane) {
        return hitGlow[playerSide ? 1 : 0][lane];
    }

    /** 1.0 right after a miss, fading to 0.0. */
    public float missGlow(boolean playerSide, int lane) {
        return missGlow[playerSide ? 1 : 0][lane];
    }

    /**
     * Tries to hit the closest player note in this lane. Returns true when a
     * note was hit. A press with no note in the window does nothing.
     */
    public boolean press(int lane) {
        if (!active || lane < 0 || lane >= 4) {
            return false;
        }

        double now = elapsedMs();
        int bestIndex = -1;
        double bestDifference = HIT_WINDOW_MS;

        for (int i = playerCursor; i < playerNotes.size(); i++) {
            RuntimeNote note = playerNotes.get(i);
            if (note.timeMs() - now > HIT_WINDOW_MS) {
                break;
            }
            if (note.judged() || note.lane() != lane) {
                continue;
            }
            double difference = Math.abs(note.timeMs() - now);
            if (difference <= bestDifference) {
                bestDifference = difference;
                bestIndex = i;
            }
        }

        if (bestIndex < 0) {
            return false;
        }

        playerNotes.get(bestIndex).markHit();
        hitGlow[1][lane] = 1.0f;
        return true;
    }

    /**
     * Advances misses and opponent auto-hits. Returns true when the song is
     * over. The audio clips are closed at that point.
     */
    public boolean update(double dtSeconds) {
        if (!active) {
            return true;
        }

        double now = elapsedMs();

        while (playerCursor < playerNotes.size()) {
            RuntimeNote note = playerNotes.get(playerCursor);
            if (note.judged()) {
                playerCursor++;
                continue;
            }
            if (now <= note.timeMs() + HIT_WINDOW_MS) {
                break;
            }
            note.markMissed();
            missGlow[1][note.lane()] = 1.0f;
            playerCursor++;
        }

        while (opponentCursor < opponentNotes.size()) {
            RuntimeNote note = opponentNotes.get(opponentCursor);
            if (note.judged()) {
                opponentCursor++;
                continue;
            }
            if (now < note.timeMs()) {
                break;
            }
            note.markHit();
            hitGlow[0][note.lane()] = 1.0f;
            opponentCursor++;
        }

        float decay = (float) Math.max(0.0, dtSeconds) * (float) GLOW_DECAY_PER_SECOND;
        for (int side = 0; side < 2; side++) {
            for (int lane = 0; lane < 4; lane++) {
                hitGlow[side][lane] = Math.max(0.0f, hitGlow[side][lane] - decay);
                missGlow[side][lane] = Math.max(0.0f, missGlow[side][lane] - decay);
            }
        }

        if (now >= durationMs) {
            stop();
            return true;
        }
        return false;
    }

    /** Stops the audio and releases every clip. Safe to call more than once. */
    public void stop() {
        active = false;
        for (Clip clip : clips) {
            try {
                if (clip.isRunning()) {
                    clip.stop();
                }
            } catch (RuntimeException ignored) {
                // Closing below still releases the line.
            }
            closeQuietly(clip);
        }
        clips.clear();
    }

    private static Clip openClip(Path file) throws Exception {
        Clip clip = null;
        try (AudioInputStream stream = AudioSystem.getAudioInputStream(file.toFile())) {
            clip = AudioSystem.getClip();
            clip.open(stream);
            return clip;
        } catch (Exception e) {
            if (clip != null) {
                closeQuietly(clip);
            }
            throw e;
        }
    }

    private static void closeQuietly(Clip clip) {
        try {
            clip.close();
        } catch (RuntimeException ignored) {
            // Nothing more can be done with a broken audio line.
        }
    }

    private static String describe(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
