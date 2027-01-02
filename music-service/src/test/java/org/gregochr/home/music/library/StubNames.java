package org.gregochr.home.music.library;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.music.provider.ArtistNames;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.state.Known;

/** Artists the test sets, and what was asked for each time. */
public final class StubNames implements ArtistNames {

    final Map<MusicItem, String> artists = new HashMap<>();
    final List<List<MusicItem>> wanted = new ArrayList<>();

    @Override
    public Known<String> artist(MusicItem item) {
        // as the real one: unknown for an album or track until a name is set
        return artists.containsKey(item) || !ArtistNames.hasArtist(item) ? Known.of(artists.get(item))
            : Known.unknown();
    }

    @Override
    public void wanted(Collection<MusicItem> items) {
        wanted.add(List.copyOf(items));
    }
}
