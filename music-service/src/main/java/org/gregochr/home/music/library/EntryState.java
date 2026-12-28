package org.gregochr.home.music.library;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.Unknown;

/**
 * The reported state of {@code entries/{key}}.
 *
 * @param id a hash of the key
 * @param online always true: an entry is a record, not a device
 * @param name what the entry is called
 * @param item what it plays
 * @param shuffle whether to shuffle, or null
 * @param artist the artist of an album or track, or null when there is none or it is named in {@code unknown}
 * @param art the path of the picture, or null; always null: no art is served (ADR-0042)
 * @param unknown the members the service does not know yet (ADR-0045): they are not stood by
 */
public record EntryState(String id, boolean online, String name, ItemBody item, Boolean shuffle, String artist,
        String art, @JsonInclude(JsonInclude.Include.NON_EMPTY) Unknown unknown) implements ReportsOnline {

    /** A state of which everything is known. */
    public EntryState(String id, boolean online, String name, ItemBody item, Boolean shuffle, String artist,
            String art) {
        this(id, online, name, item, shuffle, artist, art, Unknown.NONE);
    }

    /**
     * The entry's members before its state is built, each said or unknown.
     *
     * @param id a hash of the key
     * @param online always true
     * @param name what it is called
     * @param item what it plays
     * @param shuffle whether to shuffle
     * @param artist the artist
     * @param art the path of the picture
     */
    public record Said(Known<String> id, Known<Boolean> online, Known<String> name, Known<ItemBody> item,
                       Known<Boolean> shuffle, Known<String> artist, Known<String> art) {
    }

    /**
     * The one way the service makes a state: what is unknown is taken from the members themselves.
     *
     * @param said the members
     * @return the state
     */
    static EntryState of(Said said) {
        return new EntryState(said.id().orElse(null), said.online().orElse(false), said.name().orElse(null),
            said.item().orElse(null), said.shuffle().orElse(null), said.artist().orElse(null), said.art().orElse(null),
            Unknown.from(EntryState.class, said));
    }

    @Override
    public String toString() {
        return "EntryState[" + id + "]";
    }
}
