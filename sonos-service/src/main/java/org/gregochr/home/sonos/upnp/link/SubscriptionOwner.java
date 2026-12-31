package org.gregochr.home.sonos.upnp.link;

import java.util.Optional;

/** What the manager needs from the rest of the link. */
interface SubscriptionOwner {

    /**
     * The start of the callback URL.
     *
     * @return {@code http://<advertise>:<event-port>}, or empty while eventing is off
     */
    Optional<String> callbackBase();

    /**
     * Where the events of a subscription go.
     *
     * @param key the player and service
     * @return the lane's sink
     */
    Lane.Sink sinkFor(LinkKey key);

    /**
     * Asks for a full read of a service.
     *
     * @param key the player and service
     */
    void fullRead(LinkKey key);

    /**
     * A change on this subscription may have been missed: it ended, a new one took its place, or it was never heard.
     * Called under the subscriptions' own lock, in the step that decides it, so that no later word of the source can
     * arrive between the two: it only marks, and asks for reads without making one.
     *
     * @param key the player and service
     * @return how often its source has now been lost, or {@link Sources#NOT_COUNTED}
     */
    default long lost(LinkKey key) {
        return Sources.NOT_COUNTED;
    }

    /** A subscription became silent, or stopped being so. */
    void silenceChanged();
}
