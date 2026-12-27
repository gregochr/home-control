package org.gregochr.home.music.library;

import java.time.Duration;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the file every few seconds and hands on a reading only once it has been the same twice running, so a
 * half-saved file is not taken. The same applies at the start. A settled reading that is the one already handed on is
 * not handed on again, and one that could not be handed on is offered again.
 *
 * <p>Each read is scheduled a period after the last one ended, never at a fixed rate: after a stall a fixed rate runs
 * the missed reads back to back, and two reads a moment apart say nothing about whether a save has finished.
 *
 * <p>The loop has a liveness check: it fails when no read has finished for {@value #STALLED_PERIODS} periods, and at
 * least {@value #MIN_STALL_SECONDS} s. A wrong file is a reading like any other, so it never fails it.
 */
public final class ListReader {

    static final int STALLED_PERIODS = 10;
    static final int MIN_STALL_SECONDS = 30;
    static final String CHECK = "music list reader";

    private static final Logger LOG = LoggerFactory.getLogger(ListReader.class);

    private final Supplier<FileRead> file;
    private final Consumer<FileRead> settled;
    private final Scheduler scheduler;
    private final LongSupplier ticker;
    private final Duration period;
    private final long stallNanos;

    private volatile long lastRead;
    private volatile boolean running;
    private ScheduledHandle handle;
    /** Which start the running chain of reads belongs to, so that a read left over from an earlier one ends it. */
    private int generation;
    private FileRead previous;
    private FileRead handedOn;

    /**
     * Creates the reader and registers its liveness check.
     *
     * @param file reads the file
     * @param settled takes each settled reading
     * @param scheduler runs the reads
     * @param ticker the monotonic ticker
     * @param period how often to read
     * @param liveness where the check is registered
     */
    public ListReader(Supplier<FileRead> file, Consumer<FileRead> settled, Scheduler scheduler, LongSupplier ticker,
            Duration period, LivenessRegistry liveness) {
        this.file = Objects.requireNonNull(file, "file");
        this.settled = Objects.requireNonNull(settled, "settled");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.period = Objects.requireNonNull(period, "period");
        Duration stall = period.multipliedBy(STALLED_PERIODS);
        Duration minimum = Duration.ofSeconds(MIN_STALL_SECONDS);
        this.stallNanos = Ticker.nanos(stall.compareTo(minimum) < 0 ? minimum : stall);
        liveness.register(CHECK, this::liveness);
    }

    /** Reads at once, then every period. */
    public synchronized void start() {
        if (running) {
            return;
        }
        lastRead = ticker.getAsLong();
        running = true;
        int chain = ++generation;
        handle = scheduler.schedule(() -> tick(chain), Duration.ZERO);
    }

    /** Stops reading. Once it returns, nothing more is handed on. */
    public synchronized void stop() {
        running = false;
        if (handle != null) {
            handle.cancel();
            handle = null;
        }
    }

    private void tick(int chain) {
        // The read is outside the lock, so that a read that hangs does not hold up stop().
        try {
            FileRead read = file.get();
            take(read);
        } catch (RuntimeException e) {
            // The class only: a message or a stack trace could carry the file's text.
            LOG.error("Reading the list failed error={}", e.getClass().getName());
        } finally {
            next(chain);
        }
    }

    private synchronized void next(int chain) {
        if (running && chain == generation) {
            handle = scheduler.schedule(() -> tick(chain), period);
        }
    }

    private synchronized void take(FileRead read) {
        if (!running) {
            return;
        }
        lastRead = ticker.getAsLong();
        boolean same = read.equals(previous);
        previous = read;
        if (same && !read.equals(handedOn)) {
            // Forgotten first: if this throws part way, what was handed on before no longer stands either.
            handedOn = null;
            settled.accept(read);
            handedOn = read;
        }
    }

    private Liveness liveness() {
        if (!running || ticker.getAsLong() - lastRead < stallNanos) {
            return Liveness.OK;
        }
        return Liveness.failing("the list has not been read for "
            + Duration.ofNanos(ticker.getAsLong() - lastRead).toSeconds() + " s");
    }
}
