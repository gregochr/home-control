package org.gregochr.home.sonos.upnp.link;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The ordered queue of one subscription's events (PLAN 5.8): events are processed in arrival order, one at a time,
 * on a thread of the executor. A lane holds at most {@code capacity} events; an overflow discards the event and is a
 * gap, as is any event the {@link SeqTracker} calls one. A lane is paused while its subscription is still being
 * made: events that arrive first are held until {@link #resolve} says which SID the speaker granted.
 */
final class Lane {

    /**
     * One NOTIFY, already checked against its subscription.
     *
     * @param sid the {@code SID} header
     * @param seq the {@code SEQ} header
     * @param body the property set; never printed
     */
    record Event(String sid, long seq, String body) {

        @Override
        public String toString() {
            return "Event[seq=" + seq + ", bodyLength=" + body.length() + "]";
        }
    }

    /** Where a lane's events go. */
    interface Sink {

        /**
         * Processes an event that is next in sequence.
         *
         * @param event the event
         */
        void apply(Event event);

        /** An event was lost or discarded: read the service in full. */
        void gap();
    }

    private static final Logger LOG = LoggerFactory.getLogger(Lane.class);

    private final int capacity;
    private final Executor executor;
    private final Sink sink;
    private final Deque<Event> queue = new ArrayDeque<>();
    private SeqTracker tracker = new SeqTracker();
    private boolean paused;
    private boolean draining;
    private boolean closed;

    Lane(int capacity, Executor executor, Sink sink, boolean paused) {
        this.capacity = capacity;
        this.executor = executor;
        this.sink = sink;
        this.paused = paused;
    }

    /**
     * Adds an event.
     *
     * @param event the event
     */
    void offer(Event event) {
        boolean overflow;
        boolean start;
        synchronized (this) {
            if (closed) {
                return;
            }
            overflow = queue.size() >= capacity;
            if (!overflow) {
                queue.add(event);
            }
            start = !overflow && startDrain();
        }
        if (overflow) {
            safeGap();
        } else if (start) {
            executor.execute(this::drain);
        }
    }

    /**
     * The SUBSCRIBE answered: keeps the held events that carry the granted SID, discards the others, and starts
     * processing.
     *
     * @param sid the SID the speaker granted
     */
    void resolve(String sid) {
        boolean discarded = false;
        boolean start;
        synchronized (this) {
            Iterator<Event> held = queue.iterator();
            while (held.hasNext()) {
                if (!held.next().sid().equals(sid)) {
                    held.remove();
                    discarded = true;
                }
            }
            paused = false;
            start = !queue.isEmpty() && startDrain();
        }
        if (discarded) {
            safeGap();
        }
        if (start) {
            executor.execute(this::drain);
        }
    }

    /** The SUBSCRIBE failed: the held events are discarded, and a full read replaces them. */
    void discard() {
        boolean discarded;
        synchronized (this) {
            discarded = !queue.isEmpty();
            queue.clear();
        }
        if (discarded) {
            safeGap();
        }
    }

    /** The speaker granted a new SID on a renewal: its first event starts a new sequence. */
    void adopt() {
        synchronized (this) {
            queue.clear();
            tracker = new SeqTracker();
        }
    }

    /** Ends the lane: whatever is queued is dropped and later events are ignored. */
    void close() {
        synchronized (this) {
            closed = true;
            queue.clear();
        }
    }

    /**
     * How many events are waiting.
     *
     * @return the number queued
     */
    synchronized int size() {
        return queue.size();
    }

    private boolean startDrain() {
        if (paused || draining) {
            return false;
        }
        draining = true;
        return true;
    }

    private void drain() {
        while (true) {
            Event event;
            SeqTracker current;
            synchronized (this) {
                event = paused || closed ? null : queue.poll();
                current = tracker;
                if (event == null) {
                    draining = false;
                    return;
                }
            }
            process(event, current);
        }
    }

    private void process(Event event, SeqTracker current) {
        try {
            switch (current.accept(event.seq())) {
                case APPLY -> sink.apply(event);
                case GAP -> sink.gap();
                case DROP -> LOG.debug("A NOTIFY was old or a duplicate and was dropped");
            }
        } catch (RuntimeException e) {
            LOG.warn("An event failed to process: {}", e.getClass().getSimpleName());
            safeGap();
        }
    }

    private void safeGap() {
        try {
            sink.gap();
        } catch (RuntimeException e) {
            LOG.warn("A full read could not be requested: {}", e.getClass().getSimpleName());
        }
    }
}
