package org.gregochr.home.sonos.upnp.link;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/**
 * The one place a source of what the listeners hold is marked as lost (ADR-0045): every way of missing a change
 * comes here. It counts the losses of each, so that a read already under way when one happened restores nothing,
 * and with eventing on a source is certain only while its subscription is live, so a read of one that is not gives
 * values and restores nothing. What it tells the listeners is only enqueued by the hub, so it is told under the
 * lock, in the order it happened.
 */
final class Sources {

    private final ListenerHub hub;
    private final TopologyCache cache;
    private final Map<LinkKey, Long> losses = new HashMap<>();
    private final Set<LinkKey> unheard = new HashSet<>();
    /** Asked outside this object's lock: it takes the subscriptions' own. */
    private volatile Predicate<LinkKey> live = key -> true;

    Sources(ListenerHub hub, TopologyCache cache) {
        this.hub = hub;
        this.cache = cache;
    }

    /** Says how to tell whether a source's subscription is live. Without eventing every read is the source. */
    void liveness(Predicate<LinkKey> subscriptions) {
        this.live = subscriptions;
    }

    /**
     * With eventing on, what no player owns, the grouping and the favourites, is not certain before a subscription
     * is live.
     */
    synchronized void startUnheard() {
        hub.topologyLost(Long.MAX_VALUE);
        hub.favouritesLost();
    }

    /** Whether what is heard of this source now can be certain. */
    boolean live(LinkKey key) {
        return live.test(key);
    }

    /** How often this source has been lost: taken before a read, to see afterwards whether it still counts. */
    synchronized long losses(LinkKey key) {
        return losses.getOrDefault(key, 0L);
    }

    /** Whether the source has been lost and nothing has restored it since. */
    synchronized boolean unheard(LinkKey key) {
        return unheard.contains(key);
    }

    /** A change on this source may have been missed. */
    void lost(LinkKey key) {
        boolean certain = live(key);
        synchronized (this) {
            count(key);
            tell(key, certain);
        }
    }

    /**
     * A player cannot be heard at all. The listeners are told in the order it happened, so that one back before
     * they look is not taken as never gone.
     */
    synchronized void silenced(PlayerId player) {
        for (EventService service : new EventService[] {EventService.AV_TRANSPORT, EventService.RENDERING_CONTROL}) {
            count(new LinkKey(player, service));
            hub.sourceLost(player, service);
        }
    }

    /** Changes were dropped on their way to the listeners: every source they hear of is lost. */
    void lostAll(Topology topology, PlayerId anchor) {
        topology.players().forEach(player -> {
            lost(new LinkKey(player.id(), EventService.AV_TRANSPORT));
            lost(new LinkKey(player.id(), EventService.RENDERING_CONTROL));
        });
        lost(new LinkKey(anchor, EventService.ZONE_GROUP_TOPOLOGY));
        lost(new LinkKey(anchor, EventService.CONTENT_DIRECTORY));
    }

    /** The number to give {@link #topologyRead}: taken before the read, so that the read is numbered after it. */
    long readMark() {
        return cache.startRead();
    }

    /**
     * A read of the topology made while it was certain: it counts, and so does any made after the mark, unless the
     * source has been lost since it had this count.
     */
    synchronized void topologyRead(LinkKey key, long since, long mark) {
        if (losses(key) == since) {
            unheard.remove(key);
            hub.topologyLost(mark);
        }
    }

    /** Runs the telling if the source has not been lost since it had this count, and says whether it did. */
    synchronized boolean unlessLost(LinkKey key, long since, Runnable tell) {
        boolean unbroken = losses(key) == since;
        if (unbroken) {
            unheard.remove(key);
            tell.run();
        }
        return unbroken;
    }

    private void count(LinkKey key) {
        losses.merge(key, 1L, Long::sum);
        unheard.add(key);
    }

    private void tell(LinkKey key, boolean certain) {
        switch (key.service()) {
            case AV_TRANSPORT, RENDERING_CONTROL -> hub.sourceLost(key.player(), key.service());
            // with no live subscription no read counts, so none is numbered high enough
            case ZONE_GROUP_TOPOLOGY -> hub.topologyLost(certain ? cache.startRead() : Long.MAX_VALUE);
            default -> hub.favouritesLost(); // the content directory
        }
    }
}
