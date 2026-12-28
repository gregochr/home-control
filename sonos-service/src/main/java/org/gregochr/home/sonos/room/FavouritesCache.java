package org.gregochr.home.sonos.room;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the favourites list fresh for the catalogue (docs/PLAN.md section 5.5). It reads the list on the first
 * topology, when a ContentDirectory event says it changed, on a slow poll, and when something asks (an alias that
 * was not found). Reads are coalesced: at most one is in flight and at most one is waiting, however many requests
 * arrive. A read asked for by a miss is also rate-limited: at most one per {@link #MISS_INTERVAL}, measured on the
 * monotonic ticker, so a caller that keeps asking for an alias that is not there cannot make the service read the
 * list from a speaker over and over. Events and the poll are never held back by that limit. The cache only serves
 * the catalogue and the enqueue check; a play never trusts it.
 */
public final class FavouritesCache implements DeviceListener {

    /** The shortest time between two reads that misses ask for. */
    public static final Duration MISS_INTERVAL = Duration.ofSeconds(30);

    private static final Logger LOG = LoggerFactory.getLogger(FavouritesCache.class);

    private final Executor executor;
    private final Function<Deadline, CallResult<List<Favourite>>> source;
    private final LongSupplier ticker;
    private final Duration timeout;
    private final Consumer<List<Favourite>> sink;
    private final AtomicReference<ScheduledHandle> poll = new AtomicReference<>();
    private boolean running;
    private boolean pending;
    private boolean topologySeen;
    /** How often a change to the list may have been missed: a read begun before the last loss is not passed on. */
    private long losses;
    private Deadline missesHeldUntil;

    /**
     * Creates the cache.
     *
     * @param executor runs the reads, off the caller's thread
     * @param source reads the list from the speakers, by deadline
     * @param ticker the monotonic source the read's deadline is measured on
     * @param timeout how long one read may take
     * @param sink takes each list that was read
     */
    public FavouritesCache(Executor executor, Function<Deadline, CallResult<List<Favourite>>> source,
                           LongSupplier ticker, Duration timeout, Consumer<List<Favourite>> sink) {
        this.executor = executor;
        this.source = source;
        this.ticker = ticker;
        this.timeout = timeout;
        this.sink = sink;
    }

    /**
     * Starts the slow poll.
     *
     * @param scheduler runs the poll
     * @param period how often
     */
    public void start(Scheduler scheduler, Duration period) {
        poll.set(scheduler.scheduleAtFixedRate(this::request, period, period));
    }

    /** Stops the poll. A read already under way finishes. */
    public void stop() {
        ScheduledHandle handle = poll.getAndSet(null);
        if (handle != null) {
            handle.cancel();
        }
    }

    /** Asks for a read: it starts at once, or follows the one in flight. */
    public void request() {
        start();
    }

    /**
     * Starts a read, or marks the one in flight as wanting another.
     *
     * @return false if the executor refused the read
     */
    private boolean start() {
        synchronized (this) {
            if (running) {
                pending = true;
                return true;
            }
            running = true;
        }
        try {
            executor.execute(this::drain);
            return true;
        } catch (RejectedExecutionException e) {
            synchronized (this) {
                running = false;
                pending = false;
            }
            LOG.warn("The favourites read was not started: the executor refused it");
            return false;
        }
    }

    /**
     * Asks for a read because an alias was not found. It is as {@link #request()}, except that it does nothing if a
     * read asked for by a miss was started less than {@link #MISS_INTERVAL} ago; the caller gets the same answer
     * (the alias is unknown) either way. A read that was started and then failed still holds the window: that is
     * deliberate, so callers that keep asking for a missing alias do not hammer a speaker that is not answering. A
     * read the executor refused never started, so it does not.
     */
    public void requestOnMiss() {
        synchronized (this) {
            if (missesHeldUntil != null && !missesHeldUntil.hasPassed()) {
                return;
            }
            missesHeldUntil = Deadline.after(ticker, MISS_INTERVAL);
        }
        if (!start()) {
            synchronized (this) {
                missesHeldUntil = null;
            }
        }
    }

    private void drain() {
        boolean again = true;
        try {
            do {
                try {
                    read();
                } catch (RuntimeException e) {
                    LOG.warn("The favourites read failed unexpectedly type={}", e.getClass().getSimpleName());
                }
                synchronized (this) {
                    again = pending;
                    pending = false;
                    running = again;
                }
            } while (again);
        } finally {
            if (again) {
                synchronized (this) {
                    running = false;
                }
            }
        }
    }

    private void read() {
        long before = losses();
        CallResult<List<Favourite>> result = source.apply(Deadline.after(ticker, timeout));
        if (before != losses()) {
            LOG.debug("The favourites read began before a change was missed; the one that follows counts");
        } else if (result instanceof CallResult.Ok<List<Favourite>> ok) {
            sink.accept(ok.value());
        } else {
            LOG.debug("The favourites could not be read result={}", result.kind());
        }
    }

    @Override
    public void topologyChanged(Topology topology) {
        boolean first;
        synchronized (this) {
            first = !topologySeen;
            topologySeen = true;
        }
        if (first) {
            request();
        }
    }

    private synchronized long losses() {
        return losses;
    }

    @Override
    public void favouritesLost() {
        synchronized (this) {
            losses++;
        }
        request();
    }

    @Override
    public void favouritesChanged() {
        request();
    }
}
