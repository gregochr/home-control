package org.gregochr.home.music.provider;

import java.util.List;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * Apple Music: playlists, albums and tracks, named by their ids or share links. Albums and tracks can be searched
 * when the service is set up to ask Apple ({@code music.country}); Apple has no search for playlists.
 */
public final class AppleMusicProvider implements MusicProvider {

    private final boolean searchable;

    /**
     * Describes Apple Music.
     *
     * @param searchable whether Apple is asked at all
     */
    public AppleMusicProvider(boolean searchable) {
        this.searchable = searchable;
    }

    @Override
    public MusicItem.Provider provider() {
        return MusicItem.Provider.APPLE_MUSIC;
    }

    @Override
    public List<MusicItem.Type> types() {
        return List.of(MusicItem.Type.PLAYLIST, MusicItem.Type.ALBUM, MusicItem.Type.TRACK);
    }

    @Override
    public List<MusicItem.Type> searches() {
        return searchable ? List.of(MusicItem.Type.ALBUM, MusicItem.Type.TRACK) : List.of();
    }
}
