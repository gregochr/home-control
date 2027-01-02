package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The code that only reads the anchor (the favourites anchor, the reconciliation sweep) leaves it where it was. An
 * anchor that is offline when it is read is not replaced: the next resync, with the anchor back, still finds it, so
 * the subscriptions are not moved (two SUBSCRIBEs and two UNSUBSCRIBEs) for a read.
 */
class AnchorReadersTest {

    private final List<FakeSpeaker> speakers = new ArrayList<>();
    private LinkRig rig;

    @AfterEach
    void stop() {
        speakers.forEach(FakeSpeaker::close);
        if (rig != null) {
            rig.close();
        }
    }

    @Test
    void theReconciliationSweepReadsAnOfflineAnchorsReplacementWithoutMovingTheAnchor() {
        rig = new LinkRig(1, 2);
        Anchors anchors = new Anchors();
        List<LinkKey> requested = new ArrayList<>();
        Recovery recovery = new Recovery(rig.transport, rig.cache, rig.health, anchors, rig.told, requested::add,
            Runnable::run, new ManualScheduler(rig.clock), rig.clocks, TestTimings.normal());
        Topology topology = rig.cache.current().orElseThrow();
        topology.players().forEach(player -> rig.health.reachable(player.id(), rig.health.mark(player.id())));
        PlayerId anchor = anchors.of(topology, rig.health::usable).orElseThrow().id();
        PlayerId other = topology.players().stream().map(player -> player.id())
            .filter(id -> !id.equals(anchor)).findFirst().orElseThrow();
        rig.health.hardFailure(anchor, rig.health.mark(anchor));

        recovery.resync();

        assertThat(requested).as("the sweep read the replacement").contains(
            new LinkKey(other, EventService.ZONE_GROUP_TOPOLOGY));
        rig.health.reachable(anchor, rig.health.mark(anchor));
        assertThat(anchors.of(topology, rig.health::usable).orElseThrow().id())
            .as("the read did not move the anchor").isEqualTo(anchor);
    }

    @Test
    void theFavouritesAnchorReadsAnOfflineAnchorsReplacementWithoutMovingTheAnchor() {
        FakeSpeaker speaker = FakeSpeaker.start();
        speakers.add(speaker);
        LinkRig.answerEverything(speaker);
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.SOCKET, Optional.empty());
        ManualClock clock = new ManualClock();
        LinkCore core = new LinkCore(settings, new LinkClocks(clock, clock.ticker()), new ManualScheduler(clock),
            Runnable::run, SpeakerEndpointPolicy.production(), () -> null, () -> null);
        int port = speaker.address().getPort();
        Topology topology = Topologies.of(1, Map.of(1, port, 2, port), 1, 2);
        core.cache.offer(topology);
        topology.players().forEach(player -> {
            core.health.track(player.id());
            core.health.reachable(player.id(), core.health.mark(player.id()));
        });
        PlayerId anchor = core.anchors.of(topology, core.health::usable).orElseThrow().id();
        core.health.hardFailure(anchor, core.health.mark(anchor));

        core.transport.favourites(Deadline.after(clock.ticker(), Duration.ofSeconds(5)));

        core.health.reachable(anchor, core.health.mark(anchor));
        assertThat(core.anchors.of(topology, core.health::usable).orElseThrow().id())
            .as("the read did not move the anchor").isEqualTo(anchor);
    }
}
