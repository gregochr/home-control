package org.gregochr.home.sonos.device;

/**
 * Hears what the speakers do. Calls arrive in order, on a thread of the link, never on the thread that caused the
 * change; a listener must not block, and an exception it throws is logged and does not reach the others.
 */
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
    void playerReport(PlayerId player, PlayerReport report);

    /** The favourites may have changed, so the cache should browse again. */
    void favouritesChanged();

    /**
     * A player's reachability or API state changed.
     *
     * @param player the player
     */
    void statusChanged(PlayerId player);

    /** Discovery, the chosen household or the event state changed. */
    void householdChanged();
}
