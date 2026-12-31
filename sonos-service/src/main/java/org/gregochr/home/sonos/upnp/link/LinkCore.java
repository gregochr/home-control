package org.gregochr.home.sonos.upnp.link;

import java.util.Optional;
import java.util.concurrent.Executor;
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
        transport.looksBeforeAGrouping(this::doubtAGroupingNoSubscriptionSpeaksFor);
        this.again = new ReadAgain(this::readAgain, scheduler::schedule, this::inTopology,
            settings.timings().subscribeBackoffMin(), settings.timings().reconcilePeriod());
        this.fullReads = new FullReads(transport, hub, applied, told, sources, clocks.ticker(),
            settings.timings().callTimeout(), again);
        sources.asks(reads::request);
        this.householdReads = new HouseholdReads(sources, again::waiting, reads::request);
    }

    /** Changes were dropped before the listeners heard them. */
    void lostAll() {
        sources.lostAll(cache.current().stream().flatMap(topology -> topology.players().stream())
            .map(Player::id).toList());
    }

    /**
     * A grouping about to be published may differ from the one stood by. With the anchor's subscription not live (its
     * lease may have ended with nothing yet to notice it) more may have been missed with the change, so it is lost if
     * it was not already. With eventing off a subscription is always live (ADR-0045).
     */
    private void doubtAGroupingNoSubscriptionSpeaksFor() {
        anchorId().map(id -> new LinkKey(id, EventService.ZONE_GROUP_TOPOLOGY))
            .filter(key -> !sources.live(key))
            .ifPresent(sources::lostIfHeard);
    }

    boolean favouritesLive() {
        return anchorId().filter(id -> sources.live(new LinkKey(id, EventService.CONTENT_DIRECTORY))).isPresent();
    }

    /** A list not read while its subscription is live is asked for again, as any other source is. */
    void favouritesRead(boolean answered) {
        anchorId().map(id -> new LinkKey(id, EventService.CONTENT_DIRECTORY)).ifPresent(key -> {
            if (answered) {
                again.answered(key);
            } else if (sources.live(key)) {
                again.failed(key);
            }
        });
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
