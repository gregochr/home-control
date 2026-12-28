package org.gregochr.home.platform.client.follow;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps one stream's events in order (STEP-5, "Resume, epoch and ordering"). Each event is checked and handed to the
 * {@link StreamHandler} under this class's lock, with the generation, epoch and {@code seq} checks in the same
 * critical section, so a check and its update can never be split by another connection's late event. Whatever the
 * handler locks is taken inside this lock, never the other way round.
 *
 * <p>It keeps the run's {@code epoch}, the {@code seq} of the last event taken and the {@code Last-Event-ID} to resume
 * from. They move only when the handler returns normally. A snapshot is how an epoch change arrives. Any other event
 * is taken only if its epoch is the current one and its {@code seq} is higher than the last; gaps in {@code seq} are
 * normal and never detected. {@link #disconnected()} ends the generation, so nothing an ended connection still
 * delivers reaches the handler.
 */
final class StreamOrder {

    /** What became of one event. */
    enum Result {
        /** A snapshot was taken. */
        SNAPSHOT(false),
        /** Any other event was taken. */
        DELIVERED(false),
        /** An event at or below the last taken {@code seq}. */
        DUPLICATE(false),
        /** An event from a connection that is no longer the current one. */
        DROPPED(false),
        /** The handler threw {@link UnusableEvent}: the event is given up. */
        SKIPPED(false),
        /** The first event of a connection opened without {@code Last-Event-ID} was not a snapshot. */
        NOT_SNAPSHOT_FIRST(true),
        /** A non-snapshot event named an epoch other than the current one. */
        EPOCH_MISMATCH(true),
        /** An event arrived before any snapshot, with no starting position. */
        NO_SNAPSHOT_YET(true);

        private final boolean protocolError;

        Result(boolean protocolError) {
            this.protocolError = protocolError;
        }

        boolean protocolError() {
            return protocolError;
        }

        /** Whether the event counts as a good sign of life: it was taken, or was a harmless repeat. */
        boolean good() {
            return this == SNAPSHOT || this == DELIVERED || this == DUPLICATE;
        }
    }

    /**
     * What became of an event, and what the handler asked to have done outside the lock.
     *
     * @param result what became of it
     * @param afterwards what to run once the lock is released
     */
    record Delivery(Result result, Runnable afterwards) {
    }

    /**
     * How a connection is to open.
     *
     * @param generation the connection's generation
     * @param resumeFrom the {@code Last-Event-ID} to send, or null to start from a snapshot
     */
    record Opening(long generation, String resumeFrom) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(StreamLoop.class);
    private static final Pattern EVENT_ID = Pattern.compile("[\\x21-\\x7E]{1,128}-[0-9]{1,18}");
    private static final String SNAPSHOT_TYPE = "snapshot";

    private final StreamHandler handler;
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicInteger epochChanges = new AtomicInteger();
    private final AtomicInteger protocolErrors = new AtomicInteger();
    private final Skips skips = new Skips();
    private volatile String lastEventId;
    private volatile boolean closed;
    private String epoch;
    private long generation;
    private long lastSeq;
    private boolean resumed;
    private boolean first;

    StreamOrder(StreamHandler handler, StreamPosition start) {
        this.handler = handler;
        if (start != null) {
            epoch = start.epoch();
            lastSeq = start.seq();
            lastEventId = start.id();
        }
    }

    /** The id to send as {@code Last-Event-ID}, or null if the next connection must start from a snapshot. */
    String lastEventId() {
        return lastEventId;
    }

    int epochChanges() {
        return epochChanges.get();
    }

    int protocolErrors() {
        return protocolErrors.get();
    }

    int skippedEvents() {
        return skips.count();
    }

    /** The stream has been healthy for long enough: false if it is not yet past the events it skipped. */
    boolean recover() {
        return locked(skips::recover);
    }

    /**
     * Passes on nothing that has not begun yet, from any connection. It takes no lock, so it does not wait for a
     * handler that is running.
     */
    void close() {
        closed = true;
    }

    /**
     * Starts a connection: it becomes the current generation, and anything an older one still delivers is dropped.
     *
     * @return the generation and where to resume from
     */
    Opening begin() {
        return locked(() -> {
            generation++;
            resumed = lastEventId != null;
            first = true;
            return new Opening(generation, lastEventId);
        });
    }

    /**
     * Records that the connection's sequence broke (a payload that could not be read, or one over the size cap): the
     * {@code Last-Event-ID} is forgotten, so the next connection starts from a snapshot, and the handler is told.
     *
     * @param forGeneration the connection that saw the break
     */
    void sequenceBroken(long forGeneration) {
        locked(() -> {
            if (forGeneration == generation && !closed) {
                lastEventId = null;
                protocolErrors.incrementAndGet();
                handler.unreadable();
            }
            return null;
        });
    }

    /**
     * Passes on a sign of life that is not an event.
     *
     * @param forGeneration the connection that gave it
     */
    void heartbeat(long forGeneration) {
        locked(() -> {
            // A connection that resumes from nothing has heard nothing of the service's state until its snapshot.
            if (forGeneration == generation && !closed && (resumed || !first)) {
                handler.heartbeat();
            }
            return null;
        });
    }

    /** Passes on the time a service gave, gated as a heartbeat is. */
    void heardUpTo(long forGeneration, Instant upTo) {
        locked(() -> {
            if (forGeneration == generation && !closed && (resumed || !first)) {
                handler.heardUpTo(upTo);
            }
            return null;
        });
    }

    /**
     * Tells the handler that a connection which had opened is over. Its generation ends first: a thread of it that is
     * still reading a payload delivers nothing afterwards.
     */
    void disconnected() {
        locked(() -> {
            generation++;
            if (!closed) {
                handler.disconnected();
            }
            return null;
        });
    }

    /**
     * Takes one event.
     *
     * @param forGeneration the connection that delivered it
     * @param event the event
     * @return what became of it, and what to run now that the lock is released
     */
    Delivery apply(long forGeneration, StreamEvent event) {
        return locked(() -> applyLocked(forGeneration, event));
    }

    private Delivery applyLocked(long forGeneration, StreamEvent event) {
        if (forGeneration != generation || closed) {
            return new Delivery(Result.DROPPED, StreamHandler.NOTHING);
        }
        boolean opening = first;
        first = false;
        boolean snapshot = SNAPSHOT_TYPE.equals(event.type());
        if (!snapshot) {
            Result error = check(opening, event);
            if (error != null) {
                lastEventId = null;
                protocolErrors.incrementAndGet();
                return new Delivery(error, StreamHandler.NOTHING);
            }
            if (event.seq() <= lastSeq) {
                handler.heartbeat();
                return new Delivery(Result.DUPLICATE, StreamHandler.NOTHING);
            }
        }
        return handOver(event, snapshot);
    }

    private Delivery handOver(StreamEvent event, boolean snapshot) {
        String id = valid(event.id());
        Runnable afterwards;
        try {
            afterwards = handler.handle(new StreamEvent(event.type(), event.service(), event.epoch(),
                event.seq(), event.ts(), event.resource(), id, event.data()));
        } catch (UnusableEvent e) {
            skip(event, snapshot);
            return new Delivery(Result.SKIPPED, StreamHandler.NOTHING);
        }
        // Only now, so that a handler that threw is given the same event again.
        if (snapshot) {
            if (epoch != null && !epoch.equals(event.epoch())) {
                epochChanges.incrementAndGet();
            }
            epoch = event.epoch();
        }
        lastSeq = event.seq();
        lastEventId = id;
        skips.taken(event, snapshot);
        return new Delivery(snapshot ? Result.SNAPSHOT : Result.DELIVERED, afterwards);
    }

    private void skip(StreamEvent event, boolean snapshot) {
        lastEventId = null;
        skips.skipped(event, snapshot);
        try {
            if (!closed) {
                handler.unreadable();
            }
        } catch (RuntimeException e) {
            LOG.warn("The {} stream's handler threw {} on a skipped event", event.service(),
                e.getClass().getSimpleName());
        }
    }

    private Result check(boolean opening, StreamEvent event) {
        if (opening && !resumed) {
            return Result.NOT_SNAPSHOT_FIRST;
        }
        if (epoch == null) {
            return Result.NO_SNAPSHOT_YET;
        }
        return epoch.equals(event.epoch()) ? null : Result.EPOCH_MISMATCH;
    }

    private <T> T locked(Supplier<T> body) {
        lock.lock();
        try {
            return body.get();
        } finally {
            lock.unlock();
        }
    }

    static String valid(String id) {
        return id != null && EVENT_ID.matcher(id).matches() ? id : null;
    }
}
