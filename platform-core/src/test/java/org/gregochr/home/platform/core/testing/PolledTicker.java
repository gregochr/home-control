package org.gregochr.home.platform.core.testing;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * A ticker for code that waits in slices and reads its deadline between them (shutdown's lock waits and joins). It
 * counts its reads, so a test can tell that the waiting thread has looked at the ticker again, and it moves only
 * when the test says so ({@link #advance}) or, if built with a step, by that step on every read, so a wait that
 * nothing will end ends after a fixed number of reads however long the machine takes over them.
 *
 * <p>A read is counted only once its value has been taken, so a test that sees the count rise knows that the
 * reader has sampled the time it will act on, and that moving the ticker now is moving it after that sample.
 *
 * <p>A test that moves it by an exact amount, and then checks that the waiting thread has read it again without
 * giving up ({@link #awaitReads}), proves the budget to the nanosecond without a single real-time assertion.
 */
public final class PolledTicker implements LongSupplier {

    /**
     * How long a waiting thread may take to read the ticker a few more times. The waits it makes go in slices of
     * 1 ms or 50 ms, so a few reads take a few milliseconds; a slice grown to a second would fail this on purpose.
     */
    private static final Duration READ_PATIENCE = Duration.ofSeconds(2);

    private final AtomicLong nanos = new AtomicLong(7_000_000_000L);
    private final AtomicLong reads = new AtomicLong();
    private final long stepNanos;
    private volatile Runnable beforeCounted = () -> { };

    /** Creates a ticker that moves only when the test advances it. */
    public PolledTicker() {
        this(Duration.ZERO);
    }

    /**
     * Creates a ticker that also moves by a step on every read.
     *
     * @param step how far each read moves it; zero for none
     */
    public PolledTicker(Duration step) {
        this.stepNanos = step.toNanos();
    }

    /**
     * Moves the ticker forward.
     *
     * @param amount how far; never negative
     */
    public void advance(Duration amount) {
        if (amount.isNegative()) {
            throw new IllegalArgumentException("A ticker does not run backwards: " + amount);
        }
        nanos.addAndGet(amount.toNanos());
    }

    /**
     * Returns how many times the ticker has been read.
     *
     * @return the number of reads
     */
    public long reads() {
        return reads.get();
    }

    /**
     * Waits until the ticker has been read {@code more} times than it had, or the caller's own stop condition holds,
     * whichever is first. Because the reads that follow an {@link #advance} see the new reading, a thread that is
     * still going after this has read the ticker and decided to carry on.
     *
     * @param more how many further reads to wait for
     * @param stopped true once the thread being watched has finished
     */
    public void awaitReads(long more, BooleanSupplier stopped) {
        long target = reads.get() + more;
        await().atMost(READ_PATIENCE).pollInterval(Duration.ofMillis(1))
            .until(() -> reads.get() >= target || stopped.getAsBoolean());
    }

    @Override
    public long getAsLong() {
        long sampled = stepNanos == 0 ? nanos.get() : nanos.addAndGet(stepNanos);
        beforeCounted.run();
        reads.incrementAndGet();
        return sampled;
    }

    /**
     * Sets something to run on the reading thread after the reading is taken and before it is counted, which is the
     * moment a test can park a reader to show that a read is only counted once its value has been sampled.
     *
     * @param hook what to run
     */
    public void beforeCounted(Runnable hook) {
        beforeCounted = hook;
    }
}
