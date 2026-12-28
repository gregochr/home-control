package org.gregochr.home.sonos.upnp.link;

import java.util.HashMap;
import java.util.Map;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * The one place a source of what the listeners hold is marked as lost (ADR-0045): every way of missing a change
 * comes here. It counts the losses of each, so that a read already under way when one happened restores nothing.
 * What it tells the listeners is only enqueued by the hub, so it is told under the lock, in the order it happened.
 */
final class Sources {

    private final ListenerHub hub;
    private final TopologyCache cache;
    private final Map<LinkKey, Long> losses = new HashMap<>();

    Sources(ListenerHub hub, TopologyCache cache) {
        this.hub = hub;
        this.cache = cache;
    }

    /** How often this source has been lost: taken before a read, to see afterwards whether it still counts. */
    synchronized long losses(LinkKey key) {
        return losses.getOrDefault(key, 0L);
    }

    /** A change on this source may have been missed. */
    synchronized void lost(LinkKey key) {
        losses.merge(key, 1L, Long::sum);
        switch (key.service()) {
            case AV_TRANSPORT, RENDERING_CONTROL -> hub.sourceLost(key.player(), key.service());
            case ZONE_GROUP_TOPOLOGY -> hub.topologyLost(cache.startRead());
            default -> hub.favouritesLost(); // the content directory
        }
    }

    /**
     * A player cannot be heard at all. The listeners learn that from its status; reads under way must not undo it.
     */
    synchronized void silenced(PlayerId player) {
        losses.merge(new LinkKey(player, EventService.AV_TRANSPORT), 1L, Long::sum);
        losses.merge(new LinkKey(player, EventService.RENDERING_CONTROL), 1L, Long::sum);
    }

    /** Runs the telling if the source has not been lost since it had this count, and says whether it did. */
    synchronized boolean unlessLost(LinkKey key, long since, Runnable tell) {
        boolean unbroken = losses(key) == since;
        if (unbroken) {
            tell.run();
        }
        return unbroken;
    }
}
