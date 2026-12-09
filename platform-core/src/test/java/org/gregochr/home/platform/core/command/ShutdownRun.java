package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.PolledTicker;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A {@link CommandQueues#shutdown} that runs on a thread of its own on a {@link PolledTicker}, so a test decides
 * how far the shutdown clock has moved. The test moves the ticker by an exact amount and then either sees the shutdown
 * go on ({@link #advanceAndExpectRunning}), because the thread has read the ticker several times since and is still
 * waiting, or see it end ({@link #advanceAndExpectDone}). No assertion depends on how long anything takes in real
 * time.
 */
final class ShutdownRun {

    /** Reads of the ticker that show the shutdown thread has gone round its loops again after a move. */
    private static final int READS_TO_SETTLE = 6;

    private final PolledTicker ticker;
    private final Thread thread;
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
        this.ticker = ticker;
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

    /** Moves the ticker, lets the shutdown thread look at it again, and checks that it carries on waiting. */
    void advanceAndExpectRunning(Duration by) {
        ticker.advance(by);
        settle();
        assertThat(thread.isAlive()).as("the shutdown is still waiting after %s", by).isTrue();
    }

    /** Moves the ticker and waits for the shutdown to end. */
    void advanceAndExpectDone(Duration by) throws InterruptedException {
        ticker.advance(by);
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
}
