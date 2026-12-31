package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.testing.Eventually;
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

    /**
     * The link's executor, as production's is in what matters to a lock: nothing runs in the thread that submits it, so
     * no listener is told under its submitter's locks. Tasks wait in the order they came until the test's thread
     * drains them, one at a time, each on a thread of its own. One task can be held back.
     */
    static final class Gate implements Executor {

        private static final Duration LOOK = Duration.ofMillis(1);

        private final Queue<Runnable> ready = new ArrayDeque<>();
        private final Queue<Runnable> held = new ArrayDeque<>();
        private final Semaphore arrivals = new Semaphore(0);
        private int pass;
        private int hold;
        private boolean closing;
        private final boolean inline;

        /** A gate that is {@code inline} runs each task where it is submitted: for a rig with no listener threads. */
        Gate(boolean inline) {
            this.inline = inline;
        }

        /** Lets this many of the next tasks go their way, and holds the one after them. */
        synchronized void holdAfter(int tasks) {
            pass = tasks;
            hold = 1;
        }

        @Override
        public void execute(Runnable task) {
            if (inline) {
                task.run();
                return;
            }
            synchronized (this) {
                if (hold > 0 && pass-- <= 0) {
                    hold = 0;
                    held.add(task);
                    arrivals.release();
                    return;
                }
                if (!closing) {
                    ready.add(task);
                    return;
                }
            }
            Thread.ofPlatform().start(task);
        }

        /** Runs what waits, and what that submits, until nothing waits. */
        void drain() {
            for (Runnable next = take(); next != null; next = take()) {
                run(next);
            }
        }

        /** For a task submitted on this thread: it is held already, or never will be. */
        void assertHeld(int tasks) {
            assertThat(arrivals.tryAcquire(tasks)).isTrue();
        }

        void awaitHeld(int tasks) {
            Eventually.await("a task to hold", () -> {
                drain();
                return arrivals.tryAcquire(tasks);
            });
        }

        void runNext() {
            run(takeHeld());
            drain();
        }

        /** From now each task runs as it comes, on a thread of its own: closing the link waits for what it submits. */
        void open() {
            synchronized (this) {
                closing = true;
            }
            drain();
        }

        private synchronized Runnable take() {
            return ready.poll();
        }

        private synchronized Runnable takeHeld() {
            return held.remove();
        }

        /** Runs a task and waits for it. One that joins tasks behind it lets those run, or it would never end. */
        private void run(Runnable task) {
            Thread runner = Thread.ofPlatform().start(task);
            long start = System.nanoTime();
            try {
                while (!runner.join(LOOK)) {
                    assertThat(System.nanoTime() - start).as("a task that does not end")
                        .isLessThan(TestPatience.NETWORK.toNanos());
                    Runnable next = joining(runner) ? take() : null;
                    if (next != null) {
                        run(next);
                    }
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }

        private static boolean joining(Thread runner) {
            return Arrays.stream(runner.getStackTrace()).anyMatch(frame -> frame.getMethodName().equals("join")
                && frame.getClassName().equals(CompletableFuture.class.getName()));
        }
    }

    final ManualClock clock = new ManualClock();
    final ManualScheduler scheduler = new ManualScheduler(clock);
    final FakeSsdpChannel channel = new FakeSsdpChannel(clock);
    final RecordingReports sink = new RecordingReports();
    final Gate gate = new Gate(false);
    final FakeSpeaker speaker = FakeSpeaker.start();
    final SonosLink link;
    final RoomStates states;
    /** Reads on the thread that asks: the poll is not started, so a test asks for it. */
    final FavouritesCache favourites;
    /** Art ids are keyed with a secret of the run, so they are numbered in the order they appear. */
    private final List<String> arts = new ArrayList<>();

    LossRig() {
        this(Duration.ofSeconds(3));
    }

    /** A rig whose calls wait this long by its clock: longer, where an answer is held while time passes. */
    LossRig(Duration callTimeout) {
        this(callTimeout, speaker -> { });
    }

    /** The same over a speaker that says from the start what {@code script} then gives it to say. */
    LossRig(Duration callTimeout, Consumer<FakeSpeaker> script) {
        this(callTimeout, script, clock -> { });
    }

    /** The same with its clock set up before anything is timed on it: a ticker coupled, say. */
    LossRig(Duration callTimeout, Consumer<FakeSpeaker> script, Consumer<ManualClock> timed) {
        timed.accept(clock);
        LossSpeaker.answers(speaker, "1", 20);
        LossSpeaker.grants(speaker, "uuid:FAKE-SID-1");
        script.accept(speaker);
        LossSpeaker.found(speaker, channel);
        InetAddress loopback = InetAddress.getLoopbackAddress();
        int port = speaker.address().getPort();
        LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.of(callTimeout,
                Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(5)), TestPatience.SOCKET,
            Optional.empty());
        link = SonosLink.create(settings, new LinkClocks(clock, clock.ticker()), scheduler, gate, channel,
            new SpeakerAddresses(), address -> address.getPort() == port);
        states = new RoomStates(link.transport(), sink,
            TestSettings.pinned(Map.of(), Map.of("invented_pin", "0123456789abcdef")), StateLock.plain());
        link.transport().addListener(states);
        favourites = new FavouritesCache(Runnable::run, link.transport()::favourites,
            clock.ticker(), TestPatience.SOCKET,
            () -> states.favourites().reading(link::browsedUnderALiveSubscription,
                link::favouritesLosses,
                link::favouritesHeard, link::favouritesRead));
        link.transport().addListener(favourites);
        states.start();
        link.start();
        advance(Duration.ofSeconds(1));
    }

    /** Passes the time a second at a time, running after each what it set going. */
    void advance(Duration time) {
        gate.drain();
        for (long second = 0; second < time.toSeconds(); second++) {
            scheduler.advance(Duration.ofSeconds(1));
            gate.drain();
        }
    }

    @Override
    public void close() {
        gate.open();
        link.close();
        speaker.close();
    }

    /** The household as last reported, once what waits has run. */
    HomeState home() {
        gate.drain();
        return (HomeState) sink.latest().get(SonosKinds.HOME);
    }

    RoomState room() {
        gate.drain();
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
