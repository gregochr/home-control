package org.gregochr.home.music.provider;

import java.util.List;

import org.gregochr.home.platform.core.media.MusicItem;

/** Apple Music: playlists, albums and tracks, named by their ids or share links. Nothing is searched yet. */
public final class AppleMusicProvider implements MusicProvider {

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
        return List.of();
    }
}
