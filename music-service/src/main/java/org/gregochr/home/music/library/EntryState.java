package org.gregochr.home.music.library;

import org.gregochr.home.platform.core.state.ReportsOnline;

/**
 * The reported state of {@code entries/{key}}.
 *
 * @param id a hash of the key
 * @param online always true: an entry is a record, not a device
 * @param name what the entry is called
 * @param item what it plays
 * @param shuffle whether to shuffle, or null
 * @param artist the artist, or null; always null until names are looked up (step 12.3c)
 * @param art the path of the picture, or null; always null until art is served (step 12.3c)
 */
public record EntryState(String id, boolean online, String name, ItemBody item, Boolean shuffle, String artist,
        String art) implements ReportsOnline {

    @Override
    public String toString() {
        return "EntryState[" + id + "]";
    }
}
