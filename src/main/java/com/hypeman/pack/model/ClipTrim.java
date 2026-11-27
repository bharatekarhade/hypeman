package com.hypeman.pack.model;

/** The part of an uploaded original a clip keeps, in milliseconds from the start of the video. */
public record ClipTrim(int startMs, int endMs) {

    /** The app's ClipRole.maxDuration. */
    public static final int MAX_LENGTH_MS = 15_000;

    public int lengthMs() {
        return endMs - startMs;
    }
}
