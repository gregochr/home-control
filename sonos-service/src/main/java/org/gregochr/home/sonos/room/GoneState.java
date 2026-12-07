package org.gregochr.home.sonos.room;

/**
 * The state of a room whose player left the household. The room stays registered, and comes back if the player does.
 *
 * @param id the room's hashed id
 * @param online always false
 * @param gone always true
 */
public record GoneState(String id, boolean online, boolean gone) {

    /**
     * Builds the state.
     *
     * @param id the room's hashed id
     * @return the state
     */
    public static GoneState of(String id) {
        return new GoneState(id, false, true);
    }
}
