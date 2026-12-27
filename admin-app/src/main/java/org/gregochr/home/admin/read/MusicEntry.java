package org.gregochr.home.admin.read;

import java.util.Objects;

/**
 * One entry of the list. Its name and id are the owner's private business, so {@link #toString} leaves them out.
 *
 * @param key the key
 * @param name what it is called, or empty
 * @param provider the music service, or empty
 * @param type the kind of thing, or empty
 * @param id the provider's id, or empty
 * @param shuffle whether to shuffle, or null when the list does not say
 * @param artist the artist, or empty
 */
public record MusicEntry(String key, String name, String provider, String type, String id, Boolean shuffle,
        String artist) {

    /**
     * Checks the texts.
     *
     * @throws NullPointerException if a text is null
     */
    public MusicEntry {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(artist, "artist");
    }

    @Override
    public String toString() {
        return "MusicEntry[" + key + "]";
    }
}
