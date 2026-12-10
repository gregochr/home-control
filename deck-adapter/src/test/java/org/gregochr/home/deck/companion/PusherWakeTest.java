package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanion;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.BlockingWaiter;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Every wake-up the pusher owes: its waiter never times out and never polls, so a worker that is not signalled stays
 * parked for good and a missing {@code signalAll} fails the test deterministically. Time moves only when a test
 * advances the ticker, and a wait is only ever ended by a signal or an interrupt.
 */
class PusherWakeTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final ManualClock clock = scheduler.clock();
    private final BlockingWaiter waiter = new BlockingWaiter();
    private final FakeCompanion companion = new FakeCompanion();
    private final LivenessRegistry liveness = new LivenessRegistry();
    private Pusher pusher;

    @BeforeEach
    void startTheWorker() {
        clock.coupleTicker(new ManualTicker());
        pusher = new Pusher(PusherRig.NAMES, companion, PusherSettings.defaults(Duration.ofSeconds(60)),
            new Pusher.Environment(clock.ticker(), waiter, new FixedRandom(0.5), scheduler, liveness));
        pusher.start();
    }

    @AfterEach
    void stopTheWorker() {
        Thread worker = pusher.workerThread();
        if (worker.isAlive()) {
            worker.interrupt();
        }
    }

    private static Map<String, String> ordered(String... namesAndValues) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index < namesAndValues.length; index += 2) {
            values.put(namesAndValues[index], namesAndValues[index + 1]);
        }
        return values;
    }

    @Test
    void anOfferWakesAnIdleWorker() throws InterruptedException {
        waiter.awaitWaits(1);

        pusher.offer(Map.of("a", "1"));

        companion.awaitCalls(1);
        assertThat(companion.pushed()).containsExactly("a=1");
    }

    @Test
    void aResyncWakesAWorkerThatWaitsForTheSpacingAndSendsEverythingAgain() throws InterruptedException {
        waiter.awaitWaits(1);
        pusher.offer(Map.of("a", "1"));
        companion.awaitCalls(1);
        waiter.awaitWaits(2);
        scheduler.advance(Duration.ofMillis(50));

        pusher.resync();

        companion.awaitCalls(2);
        assertThat(companion.pushed()).containsExactly("a=1", "a=1");
    }

    @Test
    void anOfferWakesAWorkerThatWaitsForTheSpacingOnceTheSpacingIsOver() throws InterruptedException {
        waiter.awaitWaits(1);
        pusher.offer(Map.of("a", "1"));
        companion.awaitCalls(1);
        waiter.awaitWaits(2);
        scheduler.advance(Duration.ofMillis(50));

        pusher.offer(Map.of("b", "1"));

        companion.awaitCalls(2);
        assertThat(companion.pushed()).containsExactly("a=1", "b=1");
    }

    @Test
    void shuttingDownWakesAnIdleWorkerAndTheWorkersEndWakesTheCaller() throws Exception {
        waiter.awaitWaits(1);

        CompletableFuture<Void> stopping = PusherRig.async(() -> pusher.shutdown(ordered("hue_link", "offline")));

        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        assertThat(companion.pushed()).containsExactly("hue_link=offline");
        Eventually.await("the worker to end", () -> !pusher.running());
    }

    @Test
    void aWorkerInterruptedWhileWaitingEndsAndWakesAShutdownThatWaitsForIt() throws Exception {
        waiter.awaitWaits(1);
        pusher.offer(Map.of("a", "1"));
        companion.awaitCalls(1);
        waiter.awaitWaits(2);
        CompletableFuture<Void> stopping = PusherRig.async(() -> pusher.shutdown(ordered("hue_link", "offline")));
        waiter.awaitWaits(4);

        pusher.workerThread().interrupt();

        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        assertThat(companion.pushed()).as("the interrupt came before the spacing was over").containsExactly("a=1");
        Eventually.await("the worker to end", () -> !pusher.running());
    }

    @Test
    void aWorkerThatDiesOfAnErrorWakesAShutdownThatWaitsForIt() throws Exception {
        CountDownLatch inCall = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        BlockingWaiter ownWaiter = new BlockingWaiter();
        ManualScheduler ownScheduler = new ManualScheduler();
        ownScheduler.clock().coupleTicker(new ManualTicker());
        Pusher dying = new Pusher(PusherRig.NAMES, (name, value, deadline) -> {
            inCall.countDown();
            try {
                release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new LinkageError("gone");
        }, PusherSettings.defaults(Duration.ofSeconds(60)), new Pusher.Environment(ownScheduler.clock().ticker(),
            ownWaiter, new FixedRandom(0.5), ownScheduler, new LivenessRegistry()));
        dying.start();
        ownWaiter.awaitWaits(1);
        dying.offer(Map.of("a", "1"));
        assertThat(inCall.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Void> stopping = PusherRig.async(() -> dying.shutdown(Map.of()));
        ownWaiter.awaitWaits(2);

        release.countDown();

        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        assertThat(dying.running()).isFalse();
    }

    @Test
    void aStrayInterruptWhileIdleEndsTheWorkerAndTheLivenessCheckSaysSo() throws InterruptedException {
        waiter.awaitWaits(1);

        pusher.workerThread().interrupt();

        Eventually.await("the worker to end", () -> !pusher.running());
        assertThat(liveness.evaluate().healthy()).as("nobody asked it to stop").isFalse();
    }
}
