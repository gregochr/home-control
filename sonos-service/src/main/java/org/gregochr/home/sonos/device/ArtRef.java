package org.gregochr.home.sonos.device;

import java.util.Objects;

/**
 * Where a piece of artwork is, as a speaker said it: a path on a speaker or a URL. It is carried inside the service
 * and never shown: not on {@link Track}, not in {@code reported}, an event, a problem or a log line. Only its keyed
 * id ({@code ArtIds} (in the room package)) leaves the service, and {@link #toString()} shows nothing of it.
 *
 * @param uri the {@code upnp:albumArtURI}, unescaped once
 */
public record ArtRef(String uri) {

    /**
     * Checks the URI.
     *
     * @throws NullPointerException if the URI is null
     */
    public ArtRef {
        Objects.requireNonNull(uri, "uri");
    }

    @Override
    public String toString() {
        return "ArtRef[redacted]";
    }
}
