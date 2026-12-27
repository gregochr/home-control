package org.gregochr.home.music.provider;

import java.util.Objects;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * One answer to a search.
 *
 * @param item what it plays
 * @param name what the provider calls it, or null if it was not asked
 * @param artist the artist, or null
 */
public record Found(MusicItem item, String name, String artist) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if the item is null
     */
    public Found {
        Objects.requireNonNull(item, "item");
    }

    @Override
    public String toString() {
        return "Found[" + item + "]";
    }
}
