package org.gregochr.home.music.library;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.music.provider.ArtistNames;
import org.gregochr.home.platform.core.media.MusicItem;

/** Artists the test sets, and what was asked for each time. */
public final class StubNames implements ArtistNames {

    final Map<MusicItem, String> artists = new HashMap<>();
    final List<List<MusicItem>> wanted = new ArrayList<>();

    @Override
    public String artist(MusicItem item) {
        return artists.get(item);
    }

    @Override
    public void wanted(Collection<MusicItem> items) {
        wanted.add(List.copyOf(items));
    }
}
