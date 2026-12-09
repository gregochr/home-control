package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * The drain ends exactly when the shutdown time source reaches its deadline. The read counts these tests assert pin
 * the implementation (how often the drain looks at the time source), on purpose: an extra or a missing read changes
 * what a manual time source can be made to show.
 */
class DrainDeadlineTest {

    private static final Duration PATIENCE = Duration.ofSeconds(20);

    private final CountDownLatch started = new CountDownLatch(1);

    /**
     * Shuts a queue with a stuck worker down on a time source that gives the readings it is told to, and returns how
     * many times the source had been read when the queue was closed, which is when the drain ended and the abort
     * began. The abort's own deadline is the one read after that, so what is returned is the drain's reads plus one.
     */
    private long[] drainWithTimeSource(long... readings) throws InterruptedException {
        QueueHarness round = new QueueHarness();
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger readsBeforeClose = new AtomicInteger(-1);
        AtomicReference<ResourceQueue> watched = new AtomicReference<>();
        QueueDependencies deps = new QueueDependencies(round.store, round.clock, round.scheduler,
            (command, context) -> {
                started.countDown();
                new CountDownLatch(1).await();
                return new Outcome.Succeeded(false, null);
            }, round.projection, (resource, cached) -> false, round.liveness, Thread.ofVirtual().factory(),
            () -> new UUID(3, 3));
        CommandQueues queues = new CommandQueues(deps, QueueConfig.DEFAULT, () -> {
            int call = calls.getAndIncrement();
            ResourceQueue queue = watched.get();
            if (queue != null && queue.isClosed()) {
                readsBeforeClose.compareAndSet(-1, call);
            }
            return call < readings.length ? readings[call] : 100_000_000_000L;
        });
        queues.register(QueueHarness.room("lounge"));
        watched.set(queues.queueFor(QueueHarness.room("lounge")).orElseThrow());
        queues.enqueue(QueueHarness.room("lounge"), TestSpecs.on(), "c");
        queues.start();
        assertThat(started.await(20, TimeUnit.SECONDS)).isTrue();

        queues.shutdown(CommandQueues.DEFAULT_DRAIN);

        Thread worker = queues.queueFor(QueueHarness.room("lounge")).orElseThrow().workerThread();
        await().atMost(PATIENCE).until(() -> !worker.isAlive());
        return new long[] {readsBeforeClose.get()};
    }

    @Test
    void theEightSecondDrainEndsExactlyWhenTheTimeSourceReachesIt() throws InterruptedException {
        long[] justUnder = drainWithTimeSource(0, 7_999_999_999L, 8_000_000_000L);

        assertThat(justUnder[0]).isEqualTo(4);
    }

    @Test
    void theDrainDoesNotWaitOnceTheTimeSourceShowsTheDeadlineHasPassed() throws InterruptedException {
        long[] exactly = drainWithTimeSource(0, 8_000_000_000L);

        assertThat(exactly[0]).isEqualTo(3);
    }
}
