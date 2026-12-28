package org.gregochr.home.music.provider;

import java.util.Collection;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.state.Known;

/**
 * The artists of the list's items, as far as they are known. Neither method calls out or waits, so both may be used
 * while the list is being published.
 */
public interface ArtistNames {

    /**
     * The artist of an item.
     *
     * @param item the item
     * @return the name, none for an item that has no single artist, or unknown until it has been looked up
     */
    Known<String> artist(MusicItem item);

    /**
     * Whether an item has an artist to look up: only an album and a track do.
     *
     * @param item the item
     * @return true if so
     */
    static boolean hasArtist(MusicItem item) {
        return item.type() == MusicItem.Type.ALBUM || item.type() == MusicItem.Type.TRACK;
    }

    /**
     * Says which items the list holds now, so that the names of the new ones are looked up and those of the gone ones
     * forgotten.
     *
     * @param items the items
     */
    void wanted(Collection<MusicItem> items);
}
