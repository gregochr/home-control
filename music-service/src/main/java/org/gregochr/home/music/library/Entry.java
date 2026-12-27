package org.gregochr.home.music.library;

import java.util.Objects;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.MusicItem;

/**
 * One entry of the owner's list.
 *
 * @param key the key, which is the entry's identity
 * @param name what it is called
 * @param item what it plays; a share link has been turned into one
 * @param shuffle whether to shuffle, or null if the file does not say
 */
public record Entry(ResourceKey key, String name, MusicItem item, Boolean shuffle) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if the key, name or item is null
     */
    public Entry {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(item, "item");
    }

    @Override
    public String toString() {
        return "Entry[" + key + "]";
    }
}
