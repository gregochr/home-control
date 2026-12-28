package org.gregochr.home.deck.follow;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The events a stream's handler gave up as unusable: how many, one log line for each distinct one, and whether the
 * stream has since got past them. It has <em>recovered</em> when an event at or after the last skipped one's
 * {@code seq}, or of another epoch, has been taken (after a skip that can only be once a snapshot has been), or, for
 * an unusable snapshot, when any snapshot has. Until then the reconnect delay goes on growing. {@link StreamOrder}
 * calls it under its lock; the count and {@link #takeRecovered()} are safe from any thread.
 */
final class Skips {

    private static final Logger LOG = LoggerFactory.getLogger(StreamLoop.class);
    private static final int REMEMBERED = 64;
    private static final int LONGEST_TYPE = 40;

    private record Mark(String epoch, long seq, boolean snapshot) {
    }

    private final AtomicInteger count = new AtomicInteger();
    private final AtomicBoolean recovered = new AtomicBoolean();
    private final Set<String> logged = new LinkedHashSet<>();
    private Mark mark;

    int count() {
        return count.get();
    }

    /** True once for each recovery. */
    boolean takeRecovered() {
        return recovered.getAndSet(false);
    }

    void skipped(StreamEvent event, boolean snapshot) {
        count.incrementAndGet();
        if (mark == null || !mark.epoch().equals(event.epoch()) || event.seq() >= mark.seq()) {
            mark = new Mark(event.epoch(), event.seq(), snapshot);
        }
        // A snapshot's seq moves with the service, so until one is taken it is the same snapshot coming back.
        if (remember(snapshot ? snapshotKey(event) : event.epoch() + "/" + event.seq() + "/" + event.type())) {
            String type = event.type();
            LOG.warn("The {} stream skipped an event its handler cannot use: type {}, seq {}", event.service(),
                type.substring(0, Math.min(type.length(), LONGEST_TYPE)), event.seq());
        }
    }

    void taken(StreamEvent event, boolean snapshot) {
        if (snapshot) {
            logged.remove(snapshotKey(event));
        }
        if (mark != null && (!mark.epoch().equals(event.epoch()) || event.seq() >= mark.seq()
                || mark.snapshot() && snapshot)) {
            mark = null;
            recovered.set(true);
        }
    }

    private static String snapshotKey(StreamEvent event) {
        return "snapshot/" + event.epoch();
    }

    private boolean remember(String key) {
        if (!logged.add(key)) {
            return false;
        }
        Iterator<String> oldest = logged.iterator();
        if (logged.size() > REMEMBERED) {
            oldest.next();
            oldest.remove();
        }
        return true;
    }
}
