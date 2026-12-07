package org.gregochr.home.sonos.room;

import org.gregochr.home.platform.core.ResourceKey;

/** The one-room lookup behind every room endpoint: a key to the catalogue's entry, or 404. */
public final class RoomLookup {

    private final RoomStates states;

    /**
     * Creates the lookup.
     *
     * @param states the assembler that holds the catalogue
     */
    public RoomLookup(RoomStates states) {
        this.states = states;
    }

    /**
     * Finds a room.
     *
     * @param key the key from the path
     * @return the room's catalogue entry
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException 404 {@code unknown-resource} if the
     *     key is malformed, matches no room, or names a room that has left the household
     */
    public Catalogue.RoomEntry find(String key) {
        if (!ResourceKey.isValid(key)) {
            throw SonosProblems.unknownRoom();
        }
        return states.catalogue().room(ResourceKey.of(key)).orElseThrow(SonosProblems::unknownRoom);
    }
}
