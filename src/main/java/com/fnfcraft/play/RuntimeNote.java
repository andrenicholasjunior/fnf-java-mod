package com.fnfcraft.play;

/** One note while a song is playing. */
public final class RuntimeNote {
    private final double timeMs;
    private final int lane;
    private final boolean player;
    private final double sustainMs;

    private boolean judged;
    private boolean hit;
    private boolean missed;

    RuntimeNote(double timeMs, int lane, boolean player, double sustainMs) {
        this.timeMs = timeMs;
        this.lane = lane;
        this.player = player;
        this.sustainMs = sustainMs;
    }

    public double timeMs() {
        return timeMs;
    }

    public int lane() {
        return lane;
    }

    public boolean player() {
        return player;
    }

    public double sustainMs() {
        return sustainMs;
    }

    public boolean judged() {
        return judged;
    }

    public boolean hit() {
        return hit;
    }

    public boolean missed() {
        return missed;
    }

    void markHit() {
        judged = true;
        hit = true;
    }

    void markMissed() {
        judged = true;
        missed = true;
    }
}
