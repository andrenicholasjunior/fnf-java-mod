package com.fnfcraft.song;

/** A file could not be imported. The message is safe to show in the menu. */
public class ImportException extends Exception {
    public ImportException(String message) {
        super(message);
    }
}
