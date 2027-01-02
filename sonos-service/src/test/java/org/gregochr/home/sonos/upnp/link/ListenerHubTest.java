package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

class ListenerHubTest {

    /** Records each call as text. */
    private static class Recorder implements DeviceListener {
        private final List<String> calls = new ArrayList<>();
        private final boolean throwing;

        Recorder(boolean throwing) {
            this.throwing = throwing;
        }

        private synchronized void note(String call) {
            calls.add(call);
            if (throwing) {
                throw new IllegalStateException("listener failed");
            }
        }

        synchronized List<String> calls() {
            return List.copyOf(calls);
        }

        @Override
        public void topologyChanged(Topology topology) {
            note("topology " + topology.readSeq());
        }

        @Override
        public void playerReport(PlayerId player, PlayerReport report) {
            note("report");
        }

        @Override
        public void favouritesChanged() {
            note("favourites");
        }

        @Override
        public void statusChanged(PlayerId player) {
            note("status");
        }

        @Override
        public void householdChanged() {
            note("household");
        }
    }

    private static final Executor DIRECT = Runnable::run;

    @Test
    void everyKindOfChangeReachesEveryListenerInOrder() {
        ListenerHub hub = new ListenerHub(DIRECT);
        Recorder first = new Recorder(false);
        Recorder second = new Recorder(false);
        hub.add(first);
        hub.add(second);
        hub.topologyChanged(Topologies.of(3, 1));
        hub.favouritesChanged();
        hub.statusChanged(FakeIds.player(1));
        hub.householdChanged();
        hub.playerReport(FakeIds.player(1), PlayerReport.empty());
        List<String> expected = List.of("topology 3", "favourites", "status", "household", "report");
        assertThat(first.calls()).isEqualTo(expected);
        assertThat(second.calls()).isEqualTo(expected);
    }

    @Test
    void aListenerThatThrowsIsLoggedByClassAndTheOthersStillRun() {
        ListenerHub hub = new ListenerHub(DIRECT);
        Recorder bad = new Recorder(true);
        Recorder good = new Recorder(false);
        hub.add(bad);
        hub.add(good);
        try (LogCapture log = new LogCapture(ListenerHub.class)) {
            hub.favouritesChanged();
            hub.favouritesChanged();
            assertThat(log.messages()).containsExactly("A device listener threw IllegalStateException",
                "A device listener threw IllegalStateException");
            assertThat(log.everything()).noneMatch(line -> line.contains("listener failed"));
        }
        assertThat(good.calls()).containsExactly("favourites", "favourites");
        assertThat(bad.calls()).hasSize(2);
    }

    @Test
    void theCallerIsNeverHeldUpByAListenersWork() throws InterruptedException {
        CountDownLatch inListener = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        DeviceListener blocking = new Recorder(false) {
            @Override
            public void householdChanged() {
                inListener.countDown();
                try {
                    release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            ListenerHub hub = new ListenerHub(threads);
            hub.add(blocking);
            hub.householdChanged();
            assertThat(inListener.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
            // The listener is blocked, yet these return at once: they are only queued.
            hub.householdChanged();
            hub.favouritesChanged();
            release.countDown();
        }
    }

    @Test
    void serialExecutorRunsTasksInOrderAndSurvivesAThrowingOne() {
        List<Integer> order = new ArrayList<>();
        SerialExecutor serial = new SerialExecutor(DIRECT, 16, () -> { });
        try (LogCapture log = new LogCapture(SerialExecutor.class)) {
            serial.execute(() -> order.add(1));
            serial.execute(() -> {
                throw new IllegalArgumentException("secret detail");
            });
            serial.execute(() -> order.add(3));
            assertThat(log.messages()).containsExactly("A queued link task failed: IllegalArgumentException");
        }
        assertThat(order).containsExactly(1, 3);
    }

    @Test
    void aTaskQueuedWhileDrainingRunsAfterTheCurrentOneOnTheSameDrain() {
        List<String> order = new ArrayList<>();
        SerialExecutor serial = new SerialExecutor(DIRECT, 16, () -> { });
        serial.execute(() -> {
            order.add("a");
            serial.execute(() -> order.add("c"));
            order.add("b");
        });
        assertThat(order).containsExactly("a", "b", "c");
    }

    /** A backing executor that keeps what it is given until the test runs it, so nothing drains meanwhile. */
    private static final class Parked implements Executor {
        private final List<Runnable> waiting = new ArrayList<>();

        @Override
        public void execute(Runnable task) {
            waiting.add(task);
        }

        void runAll() {
            while (!waiting.isEmpty()) {
                waiting.remove(0).run();
            }
        }
    }

    @Test
    void aFullQueueDropsTheNewTasksWarnsOncePerEpisodeAndRunsTheOverflowActionForEach() {
        Parked parked = new Parked();
        List<Integer> order = new ArrayList<>();
        List<String> overflows = new ArrayList<>();
        SerialExecutor serial = new SerialExecutor(parked, 3, () -> overflows.add("overflow"));
        try (LogCapture log = new LogCapture(SerialExecutor.class)) {
            for (int i = 1; i <= 5; i++) {
                int n = i;
                serial.execute(() -> order.add(n));
            }
            assertThat(overflows).hasSize(2);
            assertThat(log.messages()).containsExactly(
                "A link task queue is full (3 waiting); tasks are dropped and state is resynchronised");
            parked.runAll();
            assertThat(order).containsExactly(1, 2, 3);
            // Once drained a new episode begins, and it is warned of again.
            for (int i = 6; i <= 10; i++) {
                int n = i;
                serial.execute(() -> order.add(n));
            }
            assertThat(log.messages()).hasSize(2);
        }
        parked.runAll();
        assertThat(order).containsExactly(1, 2, 3, 6, 7, 8);
    }

    @Test
    void aHubWhoseQueueOverflowsDropsTheCallsAndResynchronisesOnceHoweverManyWereDropped() {
        Parked parked = new Parked();
        ListenerHub hub = new ListenerHub(parked, 2);
        Recorder recorder = new Recorder(false);
        hub.add(recorder);
        AtomicInteger resyncs = new AtomicInteger();
        hub.onOverflow(() -> { }, resyncs::incrementAndGet);
        for (int i = 0; i < 6; i++) {
            hub.favouritesChanged();
        }
        parked.runAll();
        assertThat(recorder.calls()).containsExactly("favourites", "favourites");
        assertThat(resyncs.get()).isEqualTo(1);
        // The guard is released once the resynchronisation has run, so a later overflow starts another.
        for (int i = 0; i < 4; i++) {
            hub.favouritesChanged();
        }
        parked.runAll();
        assertThat(resyncs.get()).isEqualTo(2);
    }

    @Test
    void aHubWithNoOverflowActionStillDropsQuietly() {
        Parked parked = new Parked();
        ListenerHub hub = new ListenerHub(parked, 1);
        Recorder recorder = new Recorder(false);
        hub.add(recorder);
        hub.favouritesChanged();
        hub.favouritesChanged();
        parked.runAll();
        assertThat(recorder.calls()).containsExactly("favourites");
    }
}
