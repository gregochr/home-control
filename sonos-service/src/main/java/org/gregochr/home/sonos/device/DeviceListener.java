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
     * What would have told of a change to a player's AVTransport or RenderingControl was lost, so what was last heard
     * of it may be out of date until {@link #playerRead}.
     *
     * @param player the player
     * @param service the service no longer heard
     */
    default void sourceLost(PlayerId player, EventService service) {
        // Ignored unless the listener keeps what it was told.
    }

    /**
     * Something complete was heard of one of a player's services: a read of it begun since any loss, or the first
     * event of a new subscription.
     *
     * @param player the player
     * @param service the service heard
     * @param report what it said
     */
    default void playerRead(PlayerId player, EventService service, PlayerReport report) {
        playerReport(player, report);
    }

    /**
     * Changes of grouping may have been missed. A topology from a read numbered above this one restores it.
     *
     * @param readSeq the number no read begun before the loss can exceed
     */
    default void topologyLost(long readSeq) {
        // Ignored unless the listener keeps the topology.
    }

    /** Changes of the favourites may have been missed, until they are read again. */
    default void favouritesLost() {
        // Ignored unless the listener holds favourites.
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
