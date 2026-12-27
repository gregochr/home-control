package org.gregochr.home.music.provider;

import java.util.List;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * A source of music the list can name (docs/STEP-12B.md section 4): which kinds of item it has and which of them can
 * be searched. It holds no login and calls nothing; {@link Searcher} searches and {@link ArtistNames} looks up.
 */
public interface MusicProvider {

    /**
     * The provider this describes.
     *
     * @return the provider
     */
    MusicItem.Provider provider();

    /**
     * The kinds of item the list can hold from it.
     *
     * @return the types
     */
    List<MusicItem.Type> types();

    /**
     * The kinds that can be searched.
     *
     * @return the searchable types, empty if none
     */
    List<MusicItem.Type> searches();
}
