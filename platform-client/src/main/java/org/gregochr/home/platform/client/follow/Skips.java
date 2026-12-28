package org.gregochr.home.platform.client.follow;

import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The events a stream's handler gave up as unusable: how many, what is logged of them, and whether the stream has
 * since got past them. It is past them when an event at or after the last skipped one's {@code seq}, or of another
 * epoch, has been taken (after a skip that can only be once a snapshot has been), or, for an unusable snapshot, when
 * any snapshot has. The first skip is logged; while the stream has not recovered the later ones are only counted,
 * with a line at every hundredth, and {@link #recover()} says how many there were. {@link StreamOrder} calls it under
 * its lock; the count is safe from any thread.
 */
final class Skips {

    private static final Logger LOG = LoggerFactory.getLogger(StreamLoop.class);
    private static final int SAID_EVERY = 100;
    private static final int LONGEST_TYPE = 40;

    private record Mark(String epoch, long seq, boolean snapshot) {
    }

    private final AtomicInteger count = new AtomicInteger();
    private Mark mark;
    /** The skips since the last recovery. */
    private int since;
    private String service;

    int count() {
        return count.get();
    }

    void skipped(StreamEvent event, boolean snapshot) {
        count.incrementAndGet();
        if (mark == null || !mark.epoch().equals(event.epoch()) || event.seq() >= mark.seq()) {
            mark = new Mark(event.epoch(), event.seq(), snapshot);
        }
        service = event.service();
        since++;
        if (since == 1) {
            String type = event.type();
            LOG.warn("The {} stream skipped an event its handler cannot use: type {}, seq {}", service,
                type.substring(0, Math.min(type.length(), LONGEST_TYPE)), event.seq());
        } else if (since % SAID_EVERY == 0) {
            LOG.warn("The {} stream has skipped {} events without recovering", service, since);
        }
    }

    void taken(StreamEvent event, boolean snapshot) {
        if (mark != null && (!mark.epoch().equals(event.epoch()) || event.seq() >= mark.seq()
                || mark.snapshot() && snapshot)) {
            mark = null;
        }
    }

    /**
     * Called when the stream has been caught up for long enough to count as healthy.
     *
     * @return false if it has not yet got past what it skipped; otherwise true, and the next skip is a new story
     */
    boolean recover() {
        if (mark != null) {
            return false;
        }
        if (since > 1) {
            LOG.info("The {} stream recovered after skipping {} events", service, since);
        }
        since = 0;
        return true;
    }
}
