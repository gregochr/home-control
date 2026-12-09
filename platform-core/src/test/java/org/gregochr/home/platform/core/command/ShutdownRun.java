package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.gregochr.home.platform.core.testing.PolledTicker;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A {@link CommandQueues#shutdown} that runs on a thread of its own on a {@link PolledTicker}, so a test decides
 * how far the shutdown clock has moved. The test moves the ticker by an exact amount and then either sees the shutdown
 * go on ({@link #advanceAndExpectRunning}), because the thread has read the ticker several times since and is still
 * waiting, or see it end ({@link #advanceAndExpectDone}). No assertion depends on how long anything takes in real
 * time.
 *
 * <p>It also knows which phase it is in: while the ticker has moved less than the drain, no queue may be closed (the
 * drain is what is still waiting), and from then on one must be (the abort has begun, and what is still
 * waiting is the lock wait or the join). A drain that ended early would otherwise just hand over to the join and
 * look the same.
 *
 * <p>A run that a failing test leaves behind is ended by {@link #close}, which {@link #closeAll} calls from each test
 * class's {@code @AfterEach}, so no live shutdown thread leaks into the next test.
 */
final class ShutdownRun implements AutoCloseable {

    /** Reads of the ticker that show the shutdown thread has gone round its loops again after a move. */
    private static final int READS_TO_SETTLE = 6;

    private static final Queue<ShutdownRun> STARTED = new ConcurrentLinkedQueue<>();

    private final CommandQueues queues;
    private final PolledTicker ticker;
    private final Duration drain;
    private final Thread thread;
    private long movedNanos;
    private volatile boolean interruptFlagKept;
    private volatile Throwable failure;

    /**
     * Starts the shutdown and returns once it has read the ticker for the first time, which is when its first
     * deadline is fixed, so that a test that moves the ticker next moves it from that reading.
     *
     * @param queues the queues to shut down
     * @param drain how long to let them drain
     * @param ticker the ticker the queues were made with for their shutdown budgets
     * @param interrupted whether the shutdown thread starts with its interrupt flag set
     */
    ShutdownRun(CommandQueues queues, Duration drain, PolledTicker ticker, boolean interrupted) {
        this.queues = queues;
        this.ticker = ticker;
        this.drain = drain;
        long before = ticker.reads();
        thread = new Thread(() -> {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
            try {
                queues.shutdown(drain);
            } catch (RuntimeException | Error e) {
                failure = e;
            }
            interruptFlagKept = Thread.currentThread().isInterrupted();
        }, "test-shutdown");
        thread.setDaemon(true);
        STARTED.add(this);
        thread.start();
        await().atMost(TestPatience.NETWORK).pollInterval(Duration.ofMillis(1))
            .until(() -> ticker.reads() > before || !thread.isAlive());
    }

    ShutdownRun(CommandQueues queues, Duration drain, PolledTicker ticker) {
        this(queues, drain, ticker, false);
    }

    /** Waits until the shutdown thread has read the ticker enough times to have acted on its latest reading. */
    void settle() {
        ticker.awaitReads(READS_TO_SETTLE, () -> !thread.isAlive());
    }

    /**
     * Moves the ticker, lets the shutdown thread look at it again, and checks that it carries on waiting, in the
     * phase the ticker's total movement says it is in.
     */
    void advanceAndExpectRunning(Duration by) {
        ticker.advance(by);
        movedNanos += by.toNanos();
        settle();
        assertThat(thread.isAlive()).as("the shutdown is still waiting after %s", by).isTrue();
        boolean draining = movedNanos < drain.toNanos();
        List<ResourceQueue> all = queues.allQueues();
        if (draining) {
            assertThat(all).as("after %d ns of a %s drain no queue is closed yet", movedNanos, drain)
                .noneMatch(ResourceQueue::isClosed);
        } else {
            assertThat(all).as("after %d ns of a %s drain the abort has begun", movedNanos, drain)
                .anyMatch(ResourceQueue::isClosed);
        }
    }

    /** Moves the ticker and waits for the shutdown to end. */
    void advanceAndExpectDone(Duration by) throws InterruptedException {
        ticker.advance(by);
        movedNanos += by.toNanos();
        awaitDone();
    }

    /** Waits for the shutdown to end without moving the ticker. */
    void awaitDone() throws InterruptedException {
        thread.join(TestPatience.NETWORK.toMillis());
        assertThat(thread.isAlive()).as("the shutdown ended").isFalse();
        assertThat(failure).as("the shutdown threw nothing").isNull();
    }

    /** Whether the shutdown has ended. */
    boolean finished() {
        return !thread.isAlive();
    }

    /** Interrupts the shutdown thread. */
    void interrupt() {
        thread.interrupt();
    }

    /** Whether the shutdown thread's interrupt flag was set when the shutdown returned; valid once it has ended. */
    boolean interruptFlagKept() {
        return interruptFlagKept;
    }

    /** Ends a run that is still going, by moving the ticker far past every budget, and waits for the thread. */
    @Override
    public void close() {
        ticker.advance(Duration.ofDays(365));
        try {
            thread.join(TestPatience.NETWORK.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Ends every run that the current test started. */
    static void closeAll() {
        ShutdownRun run = STARTED.poll();
        while (run != null) {
            run.close();
            run = STARTED.poll();
        }
    }
}
