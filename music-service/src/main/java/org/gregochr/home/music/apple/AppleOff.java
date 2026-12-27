package org.gregochr.home.music.apple;

import java.util.Collection;
import java.util.List;

import org.gregochr.home.music.provider.ArtistNames;
import org.gregochr.home.music.provider.Found;
import org.gregochr.home.music.provider.Searcher;
import org.gregochr.home.platform.core.media.MusicItem;

/** Stands in without {@code music.country}: nothing calls Apple. */
final class AppleOff implements Searcher, ArtistNames {

    static final String DETAIL = "Apple is not asked until music.country is set in config.yaml";

    @Override
    public void requireAvailable() {
        throw Refusals.unavailable(DETAIL);
    }

    @Override
    public List<Found> search(MusicItem.Type type, String term) {
        throw Refusals.unavailable(DETAIL);
    }

    @Override
    public String artist(MusicItem item) {
        return null;
    }

    @Override
    public void wanted(Collection<MusicItem> items) {
        // nothing is looked up
    }
}
