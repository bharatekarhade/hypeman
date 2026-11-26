package com.hypeman.pack.model;

/** The part of an uploaded original a clip keeps, in milliseconds from the start of the video. */
public record ClipTrim(int startMs, int endMs) {

    public int lengthMs() {
        return endMs - startMs;
    }
}
