package org.gregochr.home.sonos.upnp.link;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.Player;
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
    private final Map<Object, Long> losses = new ConcurrentHashMap<>();
    /** Changed only under this object's lock; read by anyone, under none. */
    private final Set<Object> unheard = ConcurrentHashMap.newKeySet();
    /** Asked outside this object's lock: it takes the subscriptions' own. */
    private volatile Predicate<LinkKey> live = key -> true;
    /** With events each source has a subscription; without them only reads say what it holds. */
    private volatile boolean eventing;
    private volatile Predicate<LinkKey> leaseOver = key -> false;
    /** Asked outside this object's lock; empty when no player is, so every loss counts. */
    private volatile Supplier<Optional<PlayerId>> anchor = Optional::empty;

    /** Asked outside this object's lock: it takes the health's own. True while there is somebody to read from. */
    private volatile BooleanSupplier somebodyLeft = () -> true;
    /** As {@link #somebodyLeft}: whether one player can be read from. */
    private volatile Predicate<PlayerId> usable = player -> true;

    Sources(ListenerHub hub, TopologyCache cache) {
        this.hub = hub;
        this.cache = cache;
    }

    private volatile Consumer<LinkKey> ask = key -> { };
    private volatile Consumer<LinkKey> soon = key -> { };

    /** Says how to ask for a full read of a source. */
    void asks(Consumer<LinkKey> reads) {
        this.ask = reads;
    }

    /** Says how to ask for a read of a source shortly. */
    void asksSoon(Consumer<LinkKey> reads) {
        this.soon = reads;
    }

    /** Says how to tell whether a source's subscription is live. Without eventing every read is the source. */
    void liveness(Predicate<LinkKey> subscriptions) {
        this.live = subscriptions;
        this.eventing = true;
    }

    /** Says which subscriptions' leases have ended; asked as a report is made, so it takes no lock. */
    void leases(Predicate<LinkKey> ended) {
        this.leaseOver = ended;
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
     * Whether health lets a read of the grouping be stood by: only while there is somebody left to read from, however
     * late the answer. With events the subscription must be live as well ({@link #live}).
     */
    boolean mayBeHeard() {
        return somebodyLeft.getAsBoolean();
    }

    /** As {@link #mayBeHeard()}, for a word of one player's own source: only while that player is usable. */
    boolean mayBeHeard(PlayerId player) {
        return usable.test(player);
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

    /**
     * How often the favourites have been lost. It takes no lock, so a caller may hold one of its own: a loss counted
     * here may not have been told yet.
     */
    long favouritesLosses() {
        return losses.getOrDefault(EventService.CONTENT_DIRECTORY, 0L);
    }

    /**
     * Whether a report may not stand by this source: it was counted lost, and either nothing has made up for that or
     * the listeners have not taken in every loss counted. It takes no lock, so that a report can look as it is made.
     * A loss is unheard from its count, and untold in the hub before this object's lock is given up, so no restore
     * comes between; the two are asked in that order.
     */
    boolean doubted(Object source) {
        return unheard.contains(source) || hub.untold(source) || keyNow(source).filter(leaseOver).isPresent();
    }

    /** A source as it is asked for and subscribed to now: the household's two are the anchor's, when there is one. */
    private Optional<LinkKey> keyNow(Object source) {
        return source instanceof LinkKey key ? Optional.of(key)
            : anchor.get().map(now -> new LinkKey(now, (EventService) source));
    }

    /**
     * A browse of the favourites was heard through: it makes up for their loss, unless they have been counted lost
     * since it had this count.
     *
     * @return whether the list it gave may be stood by
     */
    synchronized boolean favouritesHeard(long since) {
        boolean unbroken = favouritesLosses() == since;
        if (unbroken) {
            unheard.remove(EventService.CONTENT_DIRECTORY);
        }
        return unbroken;
    }

    /** Whether the source has been lost and nothing has restored it since. */
    synchronized boolean unheard(LinkKey key) {
        return unheard.contains(source(key));
    }

    /** What {@link #lost} says of a loss that did not count. */
    static final long NOT_COUNTED = -1;

    /**
     * A change on this source may have been missed.
     *
     * @return how often the source has now been lost, or {@link #NOT_COUNTED}
     */
    long lost(LinkKey key) {
        long now = NOT_COUNTED;
        if (counts(key)) {
            synchronized (this) {
                count(source(key));
                tell(key);
                now = losses(key);
            }
            askTheNewAnchor(key);
        }
        return now;
    }

    /**
     * A source was found not to be vouched for. That is a loss only if it was not already one: nothing new was
     * missed, and what will restore it may be waiting.
     *
     * <p>The look that found it may be out of date by now: a grant, its first event and the read that restored the
     * source may all have come in between, or the wall clock been put back. Nothing would then make up for this loss
     * before the next reconciliation, so one read is asked for, shortly, of a player that may be heard. Where the
     * subscription is still not live that read restores nothing and, the source being lost already, asks no more:
     * the sweep or the first event sees to it.
     */
    void lostIfHeard(LinkKey key) {
        if (counts(key)) {
            boolean counted = false;
            synchronized (this) {
                if (!unheard.contains(source(key))) {
                    count(source(key));
                    tell(key);
                    counted = true;
                }
            }
            askTheNewAnchor(key);
            if (counted && (household(key) ? mayBeHeard() : mayBeHeard(key.player()))) {
                soon.accept(key);
            }
        }
    }

    /**
     * At each tick, a net under every path's own ask: whatever is still lost though a read could restore it now, and
     * has nothing on its way, is asked for once. A look can be out of date by the time its one ask runs, a wall clock
     * put forward and back most of all. A source whose subscription is not live, or whose player is not to be heard,
     * stays quiet; a household source is asked of the anchor of the time, and of nobody while there is none.
     *
     * @param onItsWay whether a read of a source is waiting or running already
     */
    void askForWhatIsLeft(Predicate<LinkKey> onItsWay) {
        unheard.stream()
            .map(this::keyNow)
            .flatMap(Optional::stream)
            .filter(key -> live(key) && (household(key) ? mayBeHeard() : mayBeHeard(key.player()))
                && !onItsWay.test(key))
            .forEach(ask);
    }

    /**
     * A browse of the favourites is under no live subscription, as it begins or as it ends: with events the list it
     * brings is not stood by, so it is lost if it was not already, and the same one ask follows. With no anchor the
     * loss is put to any player of the household; with no topology yet there is nothing to have heard.
     */
    void aListIsBrowsedUnheard() {
        if (!eventing) {
            return;
        }
        anchor.get()
            .or(() -> cache.current().flatMap(topology -> topology.players().stream().map(Player::id).findFirst()))
            .ifPresent(player -> lostIfHeard(new LinkKey(player, EventService.CONTENT_DIRECTORY)));
    }

    /**
     * A read of the grouping made for a command failed. Without events nothing else would say it, so the grouping is
     * lost and the one ask follows; with them the live subscription speaks for it, and this says nothing against it.
     */
    void aCommandsGroupingReadFailed(PlayerId from) {
        if (!eventing) {
            lostIfHeard(new LinkKey(anchor.get().orElse(from), EventService.ZONE_GROUP_TOPOLOGY));
        }
    }

    /**
     * A grouping is being read, by whoever: with events it may be stood by only as far as the anchor's subscription
     * speaks for it. With none live, the lease having ended with nothing yet to notice it, or with no anchor at all,
     * more may have been missed with what the read brings, so the grouping is lost if it was not already.
     */
    void aGroupingIsRead(PlayerId from) {
        if (!eventing) {
            return;
        }
        Optional<PlayerId> now = anchor.get();
        LinkKey key = new LinkKey(now.orElse(from), EventService.ZONE_GROUP_TOPOLOGY);
        if (now.isEmpty() || !live(key)) {
            lostIfHeard(key);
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
     * A read of the household's could not be made of the player it was for: the anchor of the time is asked in its
     * place, if there is one.
     */
    boolean askedOfTheAnchor(LinkKey key) {
        Optional<LinkKey> instead = anchor.get().map(now -> new LinkKey(now, key.service()));
        instead.ifPresent(ask);
        return instead.isPresent();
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
        hub.lost(new Losses(lost, household, household));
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
     * Tells a whole word of a player's source as restoring it, and says whether it did: the one place that decides
     * it, for a read as for the first event of a subscription. It does not restore a source lost since it had this
     * count, nor that of a player health does not call usable or of a subscription that is not live now (its lease may
     * have ended with nothing yet to notice it), which is then lost if it was not already.
     *
     * <p>Whether it is live is asked here, before this object's lock is taken, so that no caller can leave it out.
     * A caller that read the words asks as well whether it was live as the read began.
     *
     * <p>Health is asked before this object's lock is taken, never under it: health tells of a player that has gone
     * while holding its own. A player that goes after it was asked is counted lost by that telling. If the count is
     * made before the lock here is taken, it no longer matches and nothing is restored; if after, the loss follows
     * the restore, and what of the restore is still queued is told as old words.
     */
    boolean restore(LinkKey key, long since, PlayerReport report) {
        if (!mayBeHeard(key.player()) || !live(key)) {
            lostIfHeard(key);
            return false;
        }
        synchronized (this) {
            boolean unbroken = losses(key) == since;
            if (unbroken) {
                unheard.remove(source(key));
                hub.playerRead(key.player(), key.service(), report, () -> losses(key) == since);
            }
            return unbroken;
        }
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
