package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;

/**
 * The whole link over one fake speaker, driven only by what the speaker answers and sends and by the clock, so that a
 * sequence of it reads the same on the service as it was before it had a name for a loss.
 */
final class LossRig implements AutoCloseable {

    /** The link's executor, at which a task can be stopped: everything else runs where it is submitted. */
    static final class Gate implements Executor {

        private final Queue<Runnable> held = new ArrayDeque<>();
        private final Semaphore arrivals = new Semaphore(0);
        private int pass;
        private int hold;

        /** Lets this many of the next tasks run, and holds the one after them. */
        synchronized void holdAfter(int tasks) {
            pass = tasks;
            hold = 1;
        }

        @Override
        public void execute(Runnable task) {
            synchronized (this) {
                if (hold > 0 && pass-- <= 0) {
                    hold = 0;
                    held.add(task);
                    arrivals.release();
                    return;
                }
            }
            task.run();
        }

        /** For a task submitted on this thread: it is held already, or never will be. */
        void assertHeld(int tasks) {
            assertThat(arrivals.tryAcquire(tasks)).isTrue();
        }

        void awaitHeld(int tasks) throws InterruptedException {
            assertThat(arrivals.tryAcquire(tasks, TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
        }

        void runNext() {
            Runnable next;
            synchronized (this) {
                next = held.remove();
            }
            next.run();
        }
    }

    final ManualClock clock = new ManualClock();
    final ManualScheduler scheduler = new ManualScheduler(clock);
    final FakeSsdpChannel channel = new FakeSsdpChannel(clock);
    final RecordingReports sink = new RecordingReports();
    final Gate gate = new Gate();
    final FakeSpeaker speaker = FakeSpeaker.start();
    final SonosLink link;
    final RoomStates states;
    /** Art ids are keyed with a secret of the run, so they are numbered in the order they appear. */
    private final List<String> arts = new ArrayList<>();

    LossRig() {
        LossSpeaker.answers(speaker, "1", 20);
        LossSpeaker.grants(speaker, "uuid:FAKE-SID-1");
        LossSpeaker.found(speaker, channel);
        InetAddress loopback = InetAddress.getLoopbackAddress();
        int port = speaker.address().getPort();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.of(Duration.ofSeconds(3),
                Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(5)), TestPatience.SOCKET,
            Optional.empty());
        link = SonosLink.create(settings, new LinkClocks(clock, clock.ticker()), scheduler, gate, channel,
            new SpeakerAddresses(), address -> address.getPort() == port);
        states = new RoomStates(link.transport(), sink,
            TestSettings.pinned(Map.of(), Map.of("invented_pin", "0123456789abcdef")), StateLock.plain());
        link.transport().addListener(states);
        link.transport().addListener(new FavouritesCache(Runnable::run, link.transport()::favourites,
            clock.ticker(), TestPatience.SOCKET,
            () -> states.favourites().reading(link::favouritesLive, link::favouritesRead)));
        states.start();
        link.start();
        scheduler.advance(Duration.ofSeconds(1));
    }

    @Override
    public void close() {
        link.close();
        speaker.close();
    }

    HomeState home() {
        return (HomeState) sink.latest().get(SonosKinds.HOME);
    }

    RoomState room() {
        return (RoomState) sink.latest().get(SonosKinds.room(ResourceKey.of("lounge")));
    }

    private String art(String id) {
        if (id == null) {
            return null;
        }
        if (!arts.contains(id)) {
            arts.add(id);
        }
        return "art" + arts.indexOf(id);
    }

    /** The room's values, without what names them unknown. */
    String roomShown() {
        RoomState state = room();
        return shown(state.online(), state.apiDisabled(), state.coordinator(), state.members(), state.playback(),
            state.volume(), state.muted(), state.fixedVolume(), state.track().title(), state.source(),
            state.favourite(), state.item().provider(), state.item().type(), state.streamTitle(), art(state.art()));
    }

    /** The household's values, without what names them unknown. */
    String homeShown() {
        HomeState house = home();
        return shown(house.id(), house.online(), house.playersFound(), house.discovery(), house.apiDisabled(),
            house.eventsSilent(), house.unresolved(), house.relay());
    }

    private static String shown(Object... members) {
        return Stream.of(members).map(String::valueOf).collect(Collectors.joining(" "));
    }
}
