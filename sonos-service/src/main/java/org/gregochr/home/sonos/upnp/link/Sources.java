package org.gregochr.home.sonos.upnp.link;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;

/**
 * The one place a source of what the listeners hold is marked as lost (ADR-0045): every way of missing a change
 * comes here. It counts the losses of each, so that a read already under way when one happened restores nothing,
 * and with eventing on a source is certain only while its subscription is live, so a read of one that is not gives
 * values and restores nothing. The grouping and the favourites are each one source, whichever player is asked about
 * them, and only the anchor's word of losing them counts. A loss is only a flag set on the hub, so it is set under
 * the lock, in the order it happened.
 */
final class Sources {

    private final ListenerHub hub;
    private final TopologyCache cache;
    private final Map<Object, Long> losses = new HashMap<>();
    private final Set<Object> unheard = new HashSet<>();
    /** Asked outside this object's lock: it takes the subscriptions' own. */
    private volatile Predicate<LinkKey> live = key -> true;
    /** Without events the grouping and the favourites are heard only by reading them from a usable player. */
    private volatile boolean eventing;
    /** Asked outside this object's lock; empty when no player is, so every loss counts. */
    private volatile Supplier<Optional<PlayerId>> anchor = Optional::empty;

    /** Asked outside this object's lock: it takes the health's own. */
    private volatile BooleanSupplier somebodyLeft = () -> true;
    /** As {@link #somebodyLeft}: whether one player can be read from. */
    private volatile Predicate<PlayerId> usable = player -> true;

    Sources(ListenerHub hub, TopologyCache cache) {
        this.hub = hub;
        this.cache = cache;
    }

    private volatile Consumer<LinkKey> ask = key -> { };

    /** Says how to ask for a full read of a source. */
    void asks(Consumer<LinkKey> reads) {
        this.ask = reads;
    }

    /** Says how to tell whether a source's subscription is live. Without eventing every read is the source. */
    void liveness(Predicate<LinkKey> subscriptions) {
        this.live = subscriptions;
        this.eventing = true;
    }

    /** Says which player's subscriptions tell of the grouping and the favourites. */
    void anchor(Supplier<Optional<PlayerId>> current) {
        this.anchor = current;
    }

    /** Says how to tell whether there is still a player to read from, and whether one player can be read from. */
    void readsFrom(BooleanSupplier players, Predicate<PlayerId> player) {
        this.somebodyLeft = players;
        this.usable = player;
    }

    /**
     * Whether a read of the grouping can be stood by: with eventing its subscription says so, without it only while
     * there is somebody left to read from.
     */
    boolean mayBeHeard() {
        return eventing || somebodyLeft.getAsBoolean();
    }

    /** As {@link #mayBeHeard()}, for a read of one player's own source: without events only while it is usable. */
    boolean mayBeHeard(PlayerId player) {
        return eventing || usable.test(player);
    }

    /**
     * With eventing on, what no player owns, the grouping and the favourites, is not certain before a subscription
     * is live.
     */
    synchronized void startUnheard() {
        count(EventService.ZONE_GROUP_TOPOLOGY);
        count(EventService.CONTENT_DIRECTORY);
        hub.lost(new Losses(Set.of(), true, true));
    }

    /** Whether what is heard of this source now can be certain. */
    boolean live(LinkKey key) {
        return live.test(key);
    }

    /** Whether the source is lost and, without events, only a read will say it again. */
    synchronized boolean awaitsARead(LinkKey key) {
        return !eventing && unheard(key);
    }

    /** How often this source has been lost: taken before a read, to see afterwards whether it still counts. */
    synchronized long losses(LinkKey key) {
        return losses.getOrDefault(source(key), 0L);
    }

    /** Whether the source has been lost and nothing has restored it since. */
    synchronized boolean unheard(LinkKey key) {
        return unheard.contains(source(key));
    }

    /** A change on this source may have been missed. */
    void lost(LinkKey key) {
        if (counts(key)) {
            synchronized (this) {
                count(source(key));
                tell(key);
            }
            askTheNewAnchor(key);
        }
    }

    /**
     * A read found that the source cannot be vouched for. That is a loss only if it was not already one: nothing
     * new was missed, and what will restore it may be waiting.
     */
    void lostIfHeard(LinkKey key) {
        if (counts(key)) {
            synchronized (this) {
                if (!unheard.contains(source(key))) {
                    count(source(key));
                    tell(key);
                }
            }
            askTheNewAnchor(key);
        }
    }

    /**
     * Whether a player's loss counts was decided before it was counted: its successor may have been granted and read
     * in between, and nothing else would then read again before the sweep.
     */
    private void askTheNewAnchor(LinkKey key) {
        // without events a failed read is asked again after the usual wait, of whoever is the anchor by then
        if (eventing && household(key)) {
            anchor.get()
                .filter(now -> !now.equals(key.player()))
                .map(now -> new LinkKey(now, key.service()))
                .filter(live)
                .ifPresent(ask);
        }
    }

    /**
     * These players cannot be heard at all. Without eventing, when that leaves no player to read from, the grouping
     * and the favourites are lost with them: a read begun from now on restores them.
     */
    synchronized void silenced(Collection<PlayerId> players, boolean nobodyLeft) {
        lose(players, nobodyLeft && !eventing);
    }

    /** Changes were dropped on their way to the listeners: every source they hear of is lost. */
    synchronized void lostAll(Collection<PlayerId> players) {
        lose(players, true);
    }

    private void lose(Collection<PlayerId> players, boolean household) {
        Set<Losses.Source> lost = new LinkedHashSet<>();
        for (PlayerId player : players) {
            for (EventService service : new EventService[] {EventService.AV_TRANSPORT,
                EventService.RENDERING_CONTROL}) {
                count(new LinkKey(player, service));
                lost.add(new Losses.Source(player, service));
            }
        }
        if (household) {
            count(EventService.ZONE_GROUP_TOPOLOGY);
            count(EventService.CONTENT_DIRECTORY);
        }
        if (household || !lost.isEmpty()) {
            hub.lost(new Losses(lost, household, household));
        }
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
            unheard.remove(source(key));
            hub.topologyHeard(mark, () -> losses(key) == since);
        }
    }

    /**
     * Tells a whole word of a player's source as restoring it, if it has not been lost since it had this count, and
     * says whether it did.
     */
    synchronized boolean restore(LinkKey key, long since, PlayerReport report) {
        boolean unbroken = losses(key) == since;
        if (unbroken) {
            unheard.remove(source(key));
            hub.playerRead(key.player(), key.service(), report, () -> losses(key) == since);
        }
        return unbroken;
    }

    /** Whether the key is of one of the household's two services, which no one player owns. */
    static boolean household(LinkKey key) {
        return key.service() == EventService.ZONE_GROUP_TOPOLOGY || key.service() == EventService.CONTENT_DIRECTORY;
    }

    /** What is lost and read again: the service for the household's two, else the player's service. */
    static Object source(LinkKey key) {
        return household(key) ? key.service() : key;
    }

    /**
     * A player that is no longer the anchor has nothing to say of what the anchor tells, once the anchor's own
     * subscription tells it.
     */
    private boolean counts(LinkKey key) {
        return !household(key) || !eventing || anchor.get()
            .filter(now -> !now.equals(key.player()) && live.test(new LinkKey(now, key.service())))
            .isEmpty();
    }

    private void count(Object source) {
        losses.merge(source, 1L, Long::sum);
        unheard.add(source);
    }

    private void tell(LinkKey key) {
        switch (key.service()) {
            case AV_TRANSPORT, RENDERING_CONTROL -> hub.sourceLost(key.player(), key.service());
            case ZONE_GROUP_TOPOLOGY -> hub.topologyLost(Long.MAX_VALUE);
            default -> hub.favouritesLost(); // the content directory
        }
    }
}
