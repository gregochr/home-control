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
     * What a player said before a loss that has been counted since: its values are the latest there are, and it says
     * nothing of what a loss leaves only an event to say, which is where a queue was filled from.
     *
     * @param player the player
     * @param report what it said
     */
    default void oldPlayerReport(PlayerId player, PlayerReport report) {
        playerReport(player, report);
    }

    /**
     * Sources have been lost: all that was found since the last call, at once. Unless a listener takes them
     * together, each is told to {@link #sourceLost}, {@link #topologyLost} or {@link #favouritesLost}.
     *
     * @param losses what was lost
     */
    default void lost(Losses losses) {
        losses.players().forEach(source -> sourceLost(source.player(), source.service()));
        if (losses.topology()) {
            topologyLost(Long.MAX_VALUE);
        }
        if (losses.favourites()) {
            favouritesLost();
        }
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
     * Changes of grouping may have been missed. A topology from a read numbered this or higher restores it.
     *
     * @param readSeq a number above that of every read begun before the loss
     */
    default void topologyLost(long readSeq) {
        // Ignored unless the listener keeps the topology.
    }

    /**
     * Every listener has returned from being told of the losses told last: what a report doubted only because they
     * were still to be taken in, it need not any more. Said at each tick too, for a report that stood by nothing
     * only because a lease was over by a clock since put back.
     */
    default void lossesTakenIn() {
        // Ignored unless the listener reports what it holds.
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
