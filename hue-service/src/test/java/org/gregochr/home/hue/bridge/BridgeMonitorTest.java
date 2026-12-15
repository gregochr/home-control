package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The monitor's ticks, which only start work, and its shutdown, which drops, interrupts and waits. */
class BridgeMonitorTest {

    private static final Duration THIRTY = Duration.ofSeconds(30);

    private final CountDownLatch release = new CountDownLatch(1);
    private MonitorRig m;

    @AfterEach
    void stop() {
        release.countDown();
        if (m != null) {
            m.close();
        }
    }

    /**
     * A scheduler that only remembers the periodic ticks it was given (the probe, then the reconciliation), so a
     * test runs a tick when and where it likes. One-shot tasks, such as the stale-stream timer that the loop thread
     * may arm at any moment, are not kept.
     */
    private static final class CapturingScheduler implements Scheduler {
        private final List<Runnable> tasks = new CopyOnWriteArrayList<>();

        @Override
        public ScheduledHandle schedule(Runnable task, Duration delay) {
            return () -> { };
        }

        @Override
        public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
            tasks.add(task);
            return () -> { };
        }
    }

    private void holdTheProbe() {
        m.rig.fake.enqueueAt(MonitorRig.BRIDGE, FakeBridge.holdUntil(release, FakeBridge.json(200, MonitorRig.OK)));
    }

    @Test
    void aTickThatStartsAProbeReturnsAtOnceWhileTheProbeIsStillOnTheBridge() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        holdTheProbe();

        m.scheduler.advance(THIRTY);

        m.rig.fake.awaitRequestsTo(MonitorRig.BRIDGE, 1);
        assertThat(m.scheduler.failures()).isEmpty();
        release.countDown();
        assertThat(m.monitor.awaitBackground(TestPatience.NETWORK)).isTrue();
    }

    @Test
    void aTickThatFindsTheLastProbeStillGoingStartsNothingMore() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        holdTheProbe();
        m.rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));

        m.scheduler.advance(THIRTY);
        m.rig.fake.awaitRequestsTo(MonitorRig.BRIDGE, 1);
        m.scheduler.advance(THIRTY);
        assertThat(m.monitor.awaitBackground(Duration.ofMillis(100))).as("the held probe is still going").isFalse();
        release.countDown();
        assertThat(m.monitor.awaitBackground(TestPatience.NETWORK)).isTrue();

        assertThat(m.rig.fake.requestsTo(MonitorRig.BRIDGE)).hasSize(1);
    }

    @Test
    void closingTellsTheListenerNothingMoreInterruptsTheProbeInFlightAndWaitsForIt() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        holdTheProbe();
        m.scheduler.advance(THIRTY);
        m.rig.fake.awaitRequestsTo(MonitorRig.BRIDGE, 1);

        m.monitor.close();

        assertThat(m.monitor.awaitBackground(Duration.ZERO)).as("the probe has been joined").isTrue();
        m.health.record(new BridgeResult.Unreachable<>(BridgeResult.Reason.CONNECT_REFUSED));
        assertThat(m.listener.log()).containsExactly("cache", "online:true");
    }

    @Test
    void aTickThatRunsAfterCloseStartsNothing() throws Exception {
        CapturingScheduler capturing = new CapturingScheduler();
        ClientRig rig = ClientRig.start();
        try (rig) {
            BridgeClient client = rig.client(ClientRig.timings(TestPatience.SOCKET));
            BridgeMonitor monitor = new BridgeMonitor(client, new BridgeCache(ClientRig.BRIDGE_ID),
                new BridgeHealth(new RecordingListener()), MonitorRig.settings(1_000), new MonitorEnvironment(
                    rig.clock.ticker(), new ParkingWaiter(rig.clock), new FixedRandom(0.5), capturing,
                    new org.gregochr.home.platform.core.liveness.LivenessRegistry()));
            rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply());
            monitor.start();
            monitor.close();

            capturing.tasks.forEach(Runnable::run);

            assertThat(monitor.awaitBackground(TestPatience.NETWORK)).isTrue();
            assertThat(rig.fake.requestsTo(MonitorRig.BRIDGE)).isEmpty();
            assertThat(rig.fake.requestsTo(MonitorRig.GROUPED_LIGHT)).isEmpty();
        }
    }

    @Test
    void aTickParkedJustBeforeBeingAdmittedWhenCloseRunsStartsNothing() throws Exception {
        CapturingScheduler capturing = new CapturingScheduler();
        RecordingListener listener = new RecordingListener();
        ClientRig rig = ClientRig.start();
        try (rig) {
            BridgeClient client = rig.client(ClientRig.timings(TestPatience.SOCKET));
            BridgeMonitor monitor = new BridgeMonitor(client, new BridgeCache(ClientRig.BRIDGE_ID),
                new BridgeHealth(listener), MonitorRig.settings(1_000), new MonitorEnvironment(rig.clock.ticker(),
                    new ParkingWaiter(rig.clock), new FixedRandom(0.5), capturing,
                    new org.gregochr.home.platform.core.liveness.LivenessRegistry()));
            rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply());
            rig.fake.serveAlways(MonitorRig.BRIDGE, FakeBridge.json(200, MonitorRig.OK));
            monitor.start();
            CountDownLatch parked = new CountDownLatch(1);
            CountDownLatch go = new CountDownLatch(1);
            monitor.beforeAdmission(() -> {
                parked.countDown();
                awaitQuietly(go);
            });
            Thread tick = new Thread(capturing.tasks.get(0));
            tick.start();
            assertThat(parked.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

            monitor.close();
            go.countDown();
            tick.join(TestPatience.NETWORK);

            assertThat(tick.isAlive()).isFalse();
            assertThat(monitor.awaitBackground(TestPatience.NETWORK)).isTrue();
            assertThat(rig.fake.requestsTo(MonitorRig.BRIDGE)).as("no worker ran").isEmpty();
            assertThat(listener.log()).isEmpty();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aBackgroundWorkerThatIgnoresTheInterruptIsLoggedAsNotStoppedAndLeftToFinish() throws Exception {
        CapturingScheduler capturing = new CapturingScheduler();
        CountDownLatch inTask = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        Runnable stuck = () -> {
            inTask.countDown();
            boolean waiting = true;
            while (waiting) {
                try {
                    finish.await();
                    waiting = false;
                } catch (InterruptedException e) {
                    waiting = true;
                }
            }
        };
        StreamSettings quick = new StreamSettings(1_000, Duration.ofSeconds(1), Duration.ofSeconds(60),
            Duration.ofSeconds(60), MonitorRig.SLICE, Duration.ofSeconds(60), Duration.ofMillis(50));
        ClientRig rig = ClientRig.start();
        try (rig) {
            BridgeClient client = rig.client(ClientRig.timings(TestPatience.SOCKET));
            BridgeMonitor monitor = new BridgeMonitor(client, new BridgeCache(ClientRig.BRIDGE_ID),
                new BridgeHealth(new RecordingListener()), new MonitorSettings(quick, THIRTY, Duration.ofMinutes(5)),
                new MonitorEnvironment(rig.clock.ticker(), new ParkingWaiter(rig.clock), new FixedRandom(0.5),
                    capturing,
                    new org.gregochr.home.platform.core.liveness.LivenessRegistry()), stuck, stuck);
            rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply());
            monitor.start();
            capturing.tasks.get(0).run();
            assertThat(inTask.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

            try (LogCapture log = LogCapture.of(BridgeMonitor.class)) {
                monitor.close();

                assertThat(log.everything()).anyMatch(line -> line.contains("did not stop within"));
            }
            finish.countDown();
            assertThat(monitor.awaitBackground(TestPatience.NETWORK)).isTrue();
        }
    }

    @Test
    void aTickThatFindsAWorkerOfTheSameNameStillGoingStartsNoSecondOne() throws Exception {
        CapturingScheduler capturing = new CapturingScheduler();
        CountDownLatch inTask = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        Runnable held = () -> {
            runs.incrementAndGet();
            inTask.countDown();
            awaitQuietly(finish);
        };
        ClientRig rig = ClientRig.start();
        try (rig) {
            BridgeClient client = rig.client(ClientRig.timings(TestPatience.SOCKET));
            BridgeMonitor monitor = new BridgeMonitor(client, new BridgeCache(ClientRig.BRIDGE_ID),
                new BridgeHealth(new RecordingListener()), MonitorRig.settings(1_000), new MonitorEnvironment(
                    rig.clock.ticker(), new ParkingWaiter(rig.clock), new FixedRandom(0.5), capturing,
                    new org.gregochr.home.platform.core.liveness.LivenessRegistry()), held, held);
            rig.fake.enqueueAt(FakeStream.PATH, new FakeStream().reply());
            monitor.start();
            Runnable probeTick = capturing.tasks.get(0);
            probeTick.run();
            assertThat(inTask.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

            probeTick.run();
            finish.countDown();

            assertThat(monitor.awaitBackground(TestPatience.NETWORK)).isTrue();
            assertThat(runs).as("the second tick found the first worker and started nothing").hasValue(1);
            monitor.close();
        }
    }

    @Test
    void startingAfterCloseDoesNothing() throws Exception {
        m = MonitorRig.create(1_000);
        m.monitor.close();

        m.monitor.start();

        assertThat(m.monitor.loop().isAlive()).isFalse();
        assertThat(m.scheduler.pendingTasks()).isZero();
        assertThat(m.rig.fake.requests()).isEmpty();
    }

    @Test
    void aCallerInterruptedWhileWaitingForABackgroundReadKeepsItsInterruptFlag() throws Exception {
        m = MonitorRig.create(1_000);
        m.startOnline(MonitorRig.snapshot());
        holdTheProbe();
        m.scheduler.advance(THIRTY);
        m.rig.fake.awaitRequestsTo(MonitorRig.BRIDGE, 1);

        Thread.currentThread().interrupt();
        m.monitor.close();

        assertThat(Thread.interrupted()).as("the flag was restored").isTrue();
    }

    @Test
    void joinSaysWhetherTheThreadFinishedWithinTheBound() throws Exception {
        CountDownLatch finish = new CountDownLatch(1);
        Thread stuck = new Thread(() -> {
            boolean waiting = true;
            while (waiting) {
                try {
                    finish.await();
                    waiting = false;
                } catch (InterruptedException e) {
                    waiting = true;
                }
            }
        });
        stuck.start();

        assertThat(BridgeMonitor.join(stuck, Duration.ofMillis(20))).isFalse();
        Thread.currentThread().interrupt();
        assertThat(BridgeMonitor.join(stuck, Duration.ofMinutes(1))).as("an interrupt ends the wait").isTrue();
        assertThat(Thread.interrupted()).as("and the flag is restored").isTrue();
        finish.countDown();
        assertThat(BridgeMonitor.join(stuck, TestPatience.NETWORK)).isTrue();
    }
}
