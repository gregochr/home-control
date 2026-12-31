package org.gregochr.home.sonos.upnp.link;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The ordered queue of one subscription's events (PLAN 5.8): events are processed in arrival order, one at a time,
 * on a thread of the executor. A lane holds at most {@code capacity} events; an overflow discards the event and is a
 * gap, as is any event the {@link SeqTracker} calls one. A lane is paused while its subscription is still being
 * made: events that arrive first are held until {@link #resolve} says which SID the speaker granted. A lane follows
 * one SID at a time: an event of another SID is dropped when it is reached, and a renewal that moves the
 * subscription to a new SID ({@link #adopt}) starts a new {@code SEQ} sequence, so a late event of the old SID can
 * never move the new one's tracker. Events of an SID that may be the renewal's are kept apart ({@link #hold})
 * until the renewal says which it is.
 */
final class Lane {

    /**
     * One NOTIFY, already checked against its subscription.
     *
     * @param sid the {@code SID} header
     * @param seq the {@code SEQ} header
     * @param body the property set; never printed
     * @param losses how often its source had been lost when it was received
     */
    record Event(String sid, long seq, String body, long losses) {

        Event(String sid, long seq, String body) {
            this(sid, seq, body, 0);
        }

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

        /** How often the source has been lost: noted on an event as it arrives. */
        default long losses() {
            return 0;
        }

        /** An event was lost or discarded: read the service in full. */
        void gap();
    }

    private static final Logger LOG = LoggerFactory.getLogger(Lane.class);

    private final int capacity;
    private final Executor executor;
    private final Sink sink;
    private final Deque<Event> queue = new ArrayDeque<>();
    private final Deque<Event> held = new ArrayDeque<>();
    private String sid;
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
     * The event with what has been lost of its source so far noted on it. The subscription asks under its own lock, in
     * the step that decides what becomes of the event, so that a loss counted after that step is one since it arrived.
     *
     * @param event the event as it arrived
     * @return the event to {@link #offer} or {@link #hold}
     */
    Event stamped(Event event) {
        return new Event(event.sid(), event.seq(), event.body(), sink.losses());
    }

    /**
     * Adds an event.
     *
     * <p>An overflow here, and a {@code SEQ} gap found as a queued event is polled, are told after this lane's lock is
     * let go and outside the subscription's: the read they ask for follows the loss, so it is made up for. Do not mend
     * that by calling {@code gap} under this lane's lock: it takes the subscriptions' lock while holding the lane's,
     * which is taken the other way round as a delivery is decided, and the two could deadlock.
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
        boolean start;
        synchronized (this) {
            this.sid = sid;
            // another SID's events are not this subscription's: nothing of it was missed with them
            queue.removeIf(event -> !event.sid().equals(sid));
            paused = false;
            start = !queue.isEmpty() && startDrain();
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

    /**
     * Keeps an event of an SID that may be the one a renewal in flight will grant, apart from the queue. The
     * subscription calls it under its own lock, in the same step that decides the event is held, and the renewal's
     * {@link #adopt} runs under that lock too: so the event is either held before the adoption, and the adoption
     * queues it ahead of everything that arrives after, or it arrives after the adoption and is not held at all.
     *
     * @param event the event
     * @return whether the held events overflowed, so the event was lost and a full read is needed ({@link #gap})
     */
    synchronized boolean hold(Event event) {
        if (closed) {
            return false;
        }
        boolean overflow = held.size() >= capacity;
        if (!overflow) {
            held.add(event);
        }
        return overflow;
    }

    /** Asks for a full read, as a lost event does. */
    void gap() {
        safeGap();
    }

    /**
     * The renewal granted a new SID: what was queued under the old one is dropped, the new SID starts a new
     * {@code SEQ} sequence, and the held events that carry it are queued in order (the others are discarded). It
     * only changes the lane's state, so the subscription can do it in the same step as it makes the new SID the
     * active one, with no event of the new SID able to arrive in between and be cleared; {@link #resume} then starts
     * the processing.
     *
     * <p>That a new SID is one, the subscription counts as a loss of its own, in the same step. An event that arrived
     * with nothing lost since but that is taken as received after it; one that another loss came after keeps what it
     * was stamped with.
     *
     * @param newSid the SID the speaker granted
     * @param before how often the source had been lost before this step's own losses, or a number no event carries
     * @param after how often it had been lost with them
     * @return whether any held event carried it, so the subscription has already heard from the speaker
     */
    synchronized boolean adopt(String newSid, long before, long after) {
        queue.clear();
        tracker = new SeqTracker();
        sid = newSid;
        held.stream().filter(event -> event.sid().equals(newSid))
            .map(event -> event.losses() == before ? new Event(newSid, event.seq(), event.body(), after) : event)
            .forEach(queue::add);
        held.clear();
        return !queue.isEmpty();
    }

    /** Starts processing what is queued, if it is not being processed already. */
    void resume() {
        boolean start;
        synchronized (this) {
            start = !queue.isEmpty() && startDrain();
        }
        if (start) {
            executor.execute(this::drain);
        }
    }

    /** The renewal kept the SID: the events held for another one were not from this subscription. */
    synchronized void releaseHeld() {
        held.clear();
    }

    /** Ends the lane: whatever is queued is dropped and later events are ignored. */
    void close() {
        synchronized (this) {
            closed = true;
            queue.clear();
            held.clear();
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
                event = paused || closed ? null : nextOfCurrentSid();
                current = tracker;
                if (event == null) {
                    draining = false;
                    return;
                }
            }
            process(event, current);
        }
    }

    /** The next queued event of the SID being followed; an event of another SID is dropped. */
    private Event nextOfCurrentSid() {
        Event next = queue.poll();
        while (next != null && sid != null && !next.sid().equals(sid)) {
            LOG.debug("A NOTIFY of another SID was dropped");
            next = queue.poll();
        }
        return next;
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
