package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.function.Consumer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;

/**
 * The link's pieces wired together over fake speakers, one per player number, with every callback recorded and the
 * topology published so that each player's address is its fake speaker. All callbacks run on the calling thread.
 */
final class LinkRig implements AutoCloseable {

    /** A {@link ReadAgain} that asks at once, without waiting. */
    static ReadAgain atOnce(Consumer<LinkKey> request) {
        return new ReadAgain(request, (task, wait) -> task.run(), key -> true, Duration.ofSeconds(1),
            Duration.ofMinutes(1));
    }

    /** What the listeners were told. */
    static final class Heard implements DeviceListener {
        final List<Topology> topologies = new CopyOnWriteArrayList<>();
        final List<PlayerReport> reports = new CopyOnWriteArrayList<>();
        final List<PlayerId> statuses = new CopyOnWriteArrayList<>();
        final AtomicInteger favourites = new AtomicInteger();
        final AtomicInteger households = new AtomicInteger();

        @Override
        public void topologyChanged(Topology topology) {
            topologies.add(topology);
        }

        /** What was said to be lost, and what was said to be heard whole, in the order told. */
        final List<String> marks = new CopyOnWriteArrayList<>();

        @Override
        public void sourceLost(PlayerId player, EventService service) {
            marks.add("lost " + service);
        }

        @Override
        public void playerRead(PlayerId player, EventService service, PlayerReport report) {
            marks.add("read " + service);
            playerReport(player, report);
        }

        /** The number each loss of the topology came with. */
        final List<Long> lostAt = new CopyOnWriteArrayList<>();

        @Override
        public void topologyLost(long readSeq) {
            lostAt.add(readSeq);
            marks.add("lost topology");
        }

        @Override
        public void favouritesLost() {
            marks.add("lost favourites");
        }

        @Override
        public void playerReport(PlayerId player, PlayerReport report) {
            reports.add(report);
        }

        @Override
        public void favouritesChanged() {
            favourites.incrementAndGet();
        }

        @Override
        public void statusChanged(PlayerId player) {
            statuses.add(player);
        }

        @Override
        public void householdChanged() {
            households.incrementAndGet();
        }
    }

    final ManualClock clock = new ManualClock();
    final LongSupplier ticker = clock.ticker();
    final LinkClocks clocks = new LinkClocks(clock, ticker);
    final Map<Integer, FakeSpeaker> speakers = new HashMap<>();
    final Heard heard = new Heard();
    final ListenerHub hub = new ListenerHub(Runnable::run);
    final TopologyCache cache = new TopologyCache(hub::topologyChanged);
    final PlayerHealth health = new PlayerHealth(hub::statusChanged, ticker);
    final AppliedCounters applied = new AppliedCounters();
    final LastTold told = new LastTold();
    final Sources sources = new Sources(hub, cache);
    final List<LinkKey> refreshes = new ArrayList<>();
    final AtomicInteger topologyTriggers = new AtomicInteger();
    final SpeakerClient client = new SpeakerClient(ticker, TestPatience.SOCKET,
        TestPatience.SOCKET, 1_000_000);
    final SonosCalls calls = new SonosCalls(client, cache, new ZoneGroupStateParser(address -> true),
        new TransportStates());
    final LinkedTransport transport;
    volatile Optional<PlayerId> anchor = Optional.empty();

    /** Starts one fake speaker per number and publishes a topology of them, each its own group. */
    LinkRig(int... numbers) {
        this(false, numbers);
    }

    /** As {@link #LinkRig(int...)}; with {@code grouped}, all the players are in one group of the first. */
    LinkRig(boolean grouped, int... numbers) {
        Map<Integer, Integer> ports = new HashMap<>();
        for (int number : numbers) {
            FakeSpeaker speaker = FakeSpeaker.start();
            speakers.put(number, speaker);
            ports.put(number, speaker.address().getPort());
            answerEverything(speaker);
        }
        hub.add(heard);
        transport = new LinkedTransport(calls, health, cache, hub, refreshes::add, topologyTriggers::incrementAndGet,
            () -> anchor,
            () -> new HouseholdStatus(Discovery.NONE, HouseholdChoice.NONE_FOUND, List.of(), null, 0, false, false),
            () -> new DeviceStatus(0, 0, 0, 0, false));
        Topology topology = grouped ? Topologies.grouped(cache.startRead(), ports, numbers)
            : Topologies.of(cache.startRead(), ports, numbers);
        cache.offer(topology);
        topology.players().forEach(player -> health.track(player.id()));
    }

    static void answerEverything(FakeSpeaker speaker) {
        speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        speaker.answer("GetMediaInfo", Fixtures.text("soap/media-info.xml"));
        speaker.answer("GetPositionInfo", Fixtures.text("soap/position-info.xml"));
        speaker.answer("GetVolume", Fixtures.text("soap/volume.xml"));
        speaker.answer("GetMute", Fixtures.text("soap/mute.xml"));
        speaker.answer("GetOutputFixed", Fixtures.text("soap/output-fixed.xml"));
        speaker.answer("GetZoneGroupState", Fixtures.text("soap/zone-group-state.xml"));
        speaker.answer("Play", Fixtures.text("soap/play-response.xml"));
        speaker.answer("Pause", Fixtures.text("soap/pause-response.xml"));
        speaker.answer("Next", Fixtures.text("soap/next-response.xml"));
        speaker.answer("Previous", Fixtures.text("soap/previous-response.xml"));
        speaker.answer("SetVolume", Fixtures.text("soap/set-volume-response.xml"));
        speaker.answer("SetMute", Fixtures.text("soap/set-mute-response.xml"));
    }

    PlayerId player(int number) {
        return FakeIds.player(number);
    }

    FakeSpeaker speaker(int number) {
        return speakers.get(number);
    }

    Deadline later() {
        return Deadline.after(ticker, TestPatience.SOCKET);
    }

    /** The number of requests of an action every speaker has seen. */
    int count(String action) {
        return (int) speakers.values().stream().flatMap(speaker -> speaker.requests().stream())
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#" + action)).count();
    }

    @Override
    public void close() {
        client.close();
        speakers.values().forEach(FakeSpeaker::close);
    }
}
