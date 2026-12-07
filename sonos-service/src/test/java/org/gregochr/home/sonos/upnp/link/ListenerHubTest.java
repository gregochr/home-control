package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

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
        hub.playerReport(FakeIds.player(1), null);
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
        try (LogCapture log = new LogCapture()) {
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
                    release.await(TestPatience.SECONDS, TimeUnit.SECONDS);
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
        SerialExecutor serial = new SerialExecutor(DIRECT);
        try (LogCapture log = new LogCapture()) {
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
        SerialExecutor serial = new SerialExecutor(DIRECT);
        serial.execute(() -> {
            order.add("a");
            serial.execute(() -> order.add("c"));
            order.add("b");
        });
        assertThat(order).containsExactly("a", "b", "c");
    }
}
