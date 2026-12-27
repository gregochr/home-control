package org.gregochr.home.music.provider;

import java.util.Collection;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * The artists of the list's items, as far as they are known. Neither method calls out or waits, so both may be used
 * while the list is being published.
 */
public interface ArtistNames {

    /**
     * The artist of an item.
     *
     * @param item the item
     * @return the name, or null if it is not known
     */
    String artist(MusicItem item);

    /**
     * Says which items the list holds now, so that the names of the new ones are looked up and those of the gone ones
     * forgotten.
     *
     * @param items the items
     */
    void wanted(Collection<MusicItem> items);
}
