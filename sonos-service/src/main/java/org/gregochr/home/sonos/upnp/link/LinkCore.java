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

    LinkCore(LinkSettings settings, LinkClocks clocks, Scheduler scheduler, Executor executor,
             SpeakerEndpointPolicy policy,
             Supplier<HouseholdStatus> household, Supplier<DeviceStatus> status) {
        this.hub = new ListenerHub(executor);
        this.cache = new TopologyCache(hub::topologyChanged);
        this.sources = new Sources(hub, cache);
        this.health = new PlayerHealth(this::statusTurned, clocks.ticker());
        this.speaker = new SpeakerClient(clocks.ticker(), settings.connectTimeout(),
            settings.timings().callTimeout(), MAX_BODY);
        this.calls = new SonosCalls(speaker, cache, new ZoneGroupStateParser(policy), new TransportStates());
        this.reads = new CoalescedReads<>(executor, this::readFull);
        this.transport = new LinkedTransport(calls, health, cache, hub, reads::request, this::triggerTopology,
            this::anchorId, household, status);
        this.fullReads = new FullReads(transport, hub, applied, told, sources, clocks.ticker(),
            settings.timings().callTimeout(),
            // after a wait, so that a speaker sending events all the time is not read all the time
            key -> scheduler.schedule(() -> reads.request(key), settings.timings().subscribeBackoffMin()));
    }

    private void statusTurned(PlayerId player) {
        if (!health.usable(player)) {
            sources.silenced(player);
        }
        hub.statusChanged(player);
    }

    /** Changes were dropped before the listeners heard them. */
    void lostAll() {
        cache.current().ifPresent(topology -> anchorId().ifPresent(anchor -> sources.lostAll(topology, anchor)));
    }

    boolean favouritesLive() {
        return anchorId().filter(id -> sources.live(new LinkKey(id, EventService.CONTENT_DIRECTORY))).isPresent();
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
