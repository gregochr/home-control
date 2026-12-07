package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * A stream to play, as the device sees it. The URI can carry a token, so {@link #toString()} does not show it.
 *
 * @param uri the device URI, such as {@code x-rincon-mp3radio://host/path}
 * @param title the title the speaker shows
 */
public record StreamTarget(String uri, String title) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public StreamTarget {
        Objects.requireNonNull(uri, "uri");
        Objects.requireNonNull(title, "title");
    }

    @Override
    public String toString() {
        return "StreamTarget[title=" + title + "]";
    }
}
