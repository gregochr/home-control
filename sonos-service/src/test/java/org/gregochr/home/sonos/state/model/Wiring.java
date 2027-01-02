package org.gregochr.home.sonos.state.model;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.upnp.link.LinkClocks;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.LinkTimings;
import org.gregochr.home.sonos.upnp.link.ModelSeams;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.gregochr.home.sonos.upnp.link.SpeakerAddresses;

/** Builds one start of the real service over the run's clock, executor and world. */
final class Wiring {

    private Wiring() {
    }

    static void start(Run run) {
        // one watcher a run: a restart must neither drop what was caught nor leave the first one attached
        if (run.swallowed == null) {
            run.swallowed = Swallowed.watch();
        }
        run.loop.revive();
        run.service = new Run.Service();
        run.judge.newStart();
        link(run);
        Listeners.watch(run);
        states(run);
        run.service.states.start();
        run.service.link.start();
        run.service.favourites.start(run.loop, Duration.ofMinutes(10));
    }

    private static void link(Run run) {
        Loop loop = run.loop;
        Run.Service service = run.service;
        InetAddress loopback = InetAddress.getLoopbackAddress();
        List<InetSocketAddress> seeds = run.world.speakers.stream().map(s -> World.address(s.number)).toList();
        // one household in eight has no address speakers can reach, so eventing is off and the reads are the source
        run.oracle.eventing = !Script.narrow() && run.seed % 8 != 5;
        LinkSettings settings = new LinkSettings("", run.oracle.eventing ? Optional.of(loopback) : Optional.empty(),
            target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), seeds, timings(), Duration.ofSeconds(1),
            Optional.empty());
        service.link = SonosLink.create(settings, new LinkClocks(loop.wall, loop.clock.ticker()), loop, loop,
            new FakeSsdpChannel(loop.clock), new SpeakerAddresses(),
            address -> address.getPort() > 1400 && address.getPort() <= 1400 + World.PLAYERS);
        service.seams = ModelSeams.over(service.link, () -> new FakeHttp(run.world::handle));
        if (run.hubCapacity > 0) {
            service.seams.hubCapacity(run.hubCapacity);
        }
    }

    private static void states(Run run) {
        Run.Service service = run.service;
        service.states = new RoomStates(service.link.transport(), new ChangedValues(run, service.reports),
            TestSettings.defaults(), StateLock.plain());
        service.favourites = Listeners.favourites(run);
        service.link.transport().addListener(service.states);
        service.link.transport().addListener(service.favourites);
        Listeners.hook(run);
        service.seams.whereALossIsDecided(() -> run.hook("deciding a loss"));
    }

    static PlayerId id(int player) {
        return new PlayerId(FakeIds.PLAYERS.get(player - 1));
    }

    static int number(PlayerId id) {
        return FakeIds.PLAYERS.indexOf(id.uuid()) + 1;
    }

    private static LinkTimings timings() {
        LinkTimings p = LinkTimings.production();
        Duration call = Run.heldCalls == null ? p.callTimeout() : Run.heldCalls;
        return new LinkTimings(p.ssdpSends(), p.ssdpInterval(), p.ssdpWindow(), p.confirmTimeout(), p.rediscoveryMin(),
            p.rediscoveryMax(), call, p.probeTimeout(), p.probePeriod(), p.reconcilePeriod(), p.initialEventWait(),
            p.renewRetry(), p.subscribeBackoffMin(), p.subscribeBackoffMax(), p.renewFraction(), p.shutdownBudget(),
            p.laneCapacity(), p.listenerPermits(), p.maxBodyBytes(), p.livenessWindow(), p.mdnsSends(),
            p.mdnsInterval(), p.mdnsWindow());
    }
}
