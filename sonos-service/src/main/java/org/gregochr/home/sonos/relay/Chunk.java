package org.gregochr.home.sonos.relay;

/** Some audio for a listener and the song title that applies to all of it. */
public final class Chunk {

    private final byte[] audio;
    private final String title;

    Chunk(byte[] audio, String title) {
        this.audio = audio;
        this.title = title;
    }

    /** The audio; the caller owns the array. */
    public byte[] audio() {
        return audio;
    }

    /** The title, empty when the station has none. */
    public String title() {
        return title;
    }
}
