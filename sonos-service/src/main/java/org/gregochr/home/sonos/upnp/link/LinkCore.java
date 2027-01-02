package org.gregochr.home.sonos.upnp.link;

import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;

/** The state and the calls of the link: the hub, the cache, player health, the tracked transport and full reads. */
final class LinkCore {

    private static final long MAX_BODY = 2L * 1024 * 1024;

    final ListenerHub hub;
    final TopologyCache cache;
    final PlayerHealth health;
    final SpeakerClient speaker;
    final SonosCalls calls;
    final AppliedCounters applied = new AppliedCounters();
    final LastTold told = new LastTold();
    final Anchors anchors = new Anchors();
    final CoalescedReads<LinkKey> reads;
    final LinkedTransport transport;
    final Sources sources;
    private final FullReads fullReads;
    private final ReadAgain again;
    /** Whether a player's return has a full read waiting, which is then on its way. */
    private Predicate<PlayerId> returning = player -> false;
    final HouseholdReads householdReads;

    LinkCore(LinkSettings settings, LinkClocks clocks, Scheduler scheduler, Executor executor,
             SpeakerEndpointPolicy policy,
             Supplier<HouseholdStatus> household, Supplier<DeviceStatus> status) {
        this.hub = new ListenerHub(executor);
        this.cache = new TopologyCache(hub::topologyChanged);
        this.sources = new Sources(hub, cache);
        this.health = new PlayerHealth(hub::statusChanged, clocks.ticker());
        health.onUnusable(sources::silenced);
        sources.readsFrom(health::somebodyLeft, health::usable);
        sources.anchor(this::anchorId);
        this.speaker = new SpeakerClient(clocks.ticker(), settings.connectTimeout(),
            settings.timings().callTimeout(), MAX_BODY);
        this.calls = new SonosCalls(speaker, cache, new ZoneGroupStateParser(policy), new TransportStates());
        this.reads = new CoalescedReads<>(executor, this::readFull);
        this.transport = new LinkedTransport(calls, health, cache, hub, reads::request, this::triggerTopology,
            this::anchorId, household, status);
        transport.readsLossesFrom(sources::doubted);
        transport.looksBeforeAGrouping(sources::aGroupingIsRead);
        transport.looksAtAFailedGrouping(sources::aCommandsGroupingReadFailed);
        this.again = new ReadAgain(this::readAgain, scheduler::schedule, this::inTopology,
            settings.timings().subscribeBackoffMin(), settings.timings().reconcilePeriod());
        transport.looksAtAnAnsweredGrouping(
            from -> again.answered(new LinkKey(from, EventService.ZONE_GROUP_TOPOLOGY)));
        this.fullReads = new FullReads(transport, hub, applied, told, sources, clocks.ticker(),
            settings.timings().callTimeout(), again);
        sources.asks(reads::request);
        sources.asksSoon(again::soon);
        this.householdReads = new HouseholdReads(sources, this::putOff, reads::request);
    }

    /** Where a return's waiting read is asked about; called once, before the link starts. */
    void returnsAwaited(Predicate<PlayerId> awaited) {
        returning = awaited;
    }

    /** Whether a read of the source is to be made later: as a retry, or as its player's return. */
    private boolean putOff(LinkKey key) {
        return again.waiting(key) || returning.test(key.player());
    }

    /**
     * At each tick: see {@link Sources#askForWhatIsLeft}. Then what is held is reported once more, since what a
     * report stands by goes by a lease's end too, which only the clocks say: a clock put back is published by this.
     */
    void askForWhatIsLeft() {
        sources.askForWhatIsLeft(key -> putOff(key) || reads.busy(key));
        hub.reportAgain();
    }

    /** Changes were dropped before the listeners heard them. */
    void lostAll() {
        sources.lostAll(cache.current().stream().flatMap(topology -> topology.players().stream())
            .map(Player::id).toList());
    }

    /** Asked by a browse as it begins and as it ends: a no counts the list lost if it was heard. */
    boolean browsedUnderALiveSubscription() {
        boolean live = anchorId().filter(id -> sources.live(new LinkKey(id, EventService.CONTENT_DIRECTORY)))
            .isPresent();
        if (!live) {
            sources.aListIsBrowsedUnheard();
        }
        return live;
    }

    /** A list not read while its subscription is live is asked for again, as any other source is. */
    void favouritesRead(boolean answered) {
        Optional<LinkKey> key = anchorId().map(id -> new LinkKey(id, EventService.CONTENT_DIRECTORY));
        if (answered) {
            key.ifPresent(again::answered);
        } else {
            // a list that is not current is counted lost, or has an ask waiting: without one of them nothing asks
            key.filter(sources::live).ifPresentOrElse(again::failed, sources::aListIsBrowsedUnheard);
        }
    }

    /** The grouping and the favourites are the household's: they are asked of whoever is the anchor by then. */
    private void readAgain(LinkKey key) {
        reads.request(Sources.household(key)
            ? anchorId().map(now -> new LinkKey(now, key.service())).orElse(key)
            : key);
    }

    /** Only a player's own sources are forgotten with it. */
    private boolean inTopology(LinkKey key) {
        return Sources.household(key) || cache.current()
            .map(topology -> topology.players().stream().anyMatch(player -> player.id().equals(key.player())))
            .orElse(true);
    }

    private void readFull(LinkKey key) {
        fullReads.read(key);
    }

    private void triggerTopology() {
        anchorId().ifPresent(player -> reads.request(new LinkKey(player, EventService.ZONE_GROUP_TOPOLOGY)));
    }

    private Optional<PlayerId> anchorId() {
        return cache.current().flatMap(topology -> anchors.peek(topology, health::usable))
            .map(Player::id);
    }
}
