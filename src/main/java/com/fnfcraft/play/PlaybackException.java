package com.fnfcraft.play;

/** A song could not start. The message is safe to show in the menu. */
public class PlaybackException extends Exception {
    public PlaybackException(String message) {
        super(message);
    }
}
