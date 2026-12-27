package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * One answer of a search. A search and what it finds are private, so {@link #toString} says only the kind.
 *
 * @param provider the music service
 * @param type the kind of thing
 * @param id the provider's id
 * @param name its name, or empty for a share link
 * @param artist the artist, or empty
 */
public record MusicResult(String provider, String type, String id, String name, String artist) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicResult {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(artist, "artist");
    }

    @Override
    public String toString() {
        return "MusicResult[" + provider + ":" + type + "]";
    }
}
