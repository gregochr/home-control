package org.gregochr.home.music.provider;

import java.util.List;

import org.gregochr.home.platform.core.media.MusicItem;

/** Global Player: its stations, by their fixed numbers on Sonos. There is nothing to search. */
public final class GlobalPlayerProvider implements MusicProvider {

    @Override
    public MusicItem.Provider provider() {
        return MusicItem.Provider.GLOBAL_PLAYER;
    }

    @Override
    public List<MusicItem.Type> types() {
        return List.of(MusicItem.Type.STATION);
    }

    @Override
    public List<MusicItem.Type> searches() {
        return List.of();
    }
}
