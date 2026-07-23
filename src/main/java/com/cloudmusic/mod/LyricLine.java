package com.cloudmusic.mod;

/** A single lyric line with its timestamp in milliseconds. */
public class LyricLine {
    public final long timestamp; // ms
    public final String text;

    public LyricLine(long timestamp, String text) {
        this.timestamp = timestamp;
        this.text = text;
    }
}
