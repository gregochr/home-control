package org.gregochr.home.sonos.device;

/**
 * Hears what the speakers do. Calls arrive in order, on a thread of the link, never on the thread that caused the
 * change; a listener must not block, and an exception it throws is logged and does not reach the others. A
 * listener overrides what it needs: all but the topology do nothing unless it does.
 */
@FunctionalInterface
public interface DeviceListener {

    /**
     * A newer topology was published.
     *
     * @param topology the household
     */
    void topologyChanged(Topology topology);

    /**
     * A player reported something, from an event or a full read: a partial, holding only what it carried.
     *
     * @param player the player
     * @param report what it said
     */
    default void playerReport(PlayerId player, PlayerReport report) {
        // Ignored unless the listener wants reports.
    }

    /**
     * Events of what a player plays were lost or could not be read, so what only an event says may be out of date.
     *
     * @param player the player
     */
    default void eventsLost(PlayerId player) {
        // Ignored unless the listener keeps what events said.
    }

    /** The favourites may have changed, so the cache should browse again. */
    default void favouritesChanged() {
        // Ignored unless the listener holds favourites.
    }

    /**
     * A player's reachability or API state changed.
     *
     * @param player the player
     */
    default void statusChanged(PlayerId player) {
        // Ignored unless the listener follows status.
    }

    /** Discovery, the chosen household or the event state changed. */
    default void householdChanged() {
        // Ignored unless the listener follows the household.
    }
}
