package org.gregochr.home.sonos.upnp.link;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A counter per (player, service), bumped on every NOTIFY that is applied. A full read captures it when it starts and
 * discards its result if it has moved when the read ends, so a read never overwrites a newer event. Each key also
 * has a lock: an applied event holds it while it bumps the counter, updates what the listeners were last told and
 * queues its report, and a full read holds it while it checks the counter and does the same, so neither can slip
 * between the other's check and its update. Nothing under it does I/O.
 */
final class AppliedCounters {

    private final Map<LinkKey, AtomicLong> counters = new ConcurrentHashMap<>();
    private final Map<LinkKey, Object> locks = new ConcurrentHashMap<>();

    /** The lock of one key, for the check-update-queue window of an event or a full read. */
    Object lock(LinkKey key) {
        return locks.computeIfAbsent(key, k -> new Object());
    }

    long get(LinkKey key) {
        AtomicLong counter = counters.get(key);
        return counter == null ? 0 : counter.get();
    }

    void bump(LinkKey key) {
        counters.computeIfAbsent(key, k -> new AtomicLong()).incrementAndGet();
    }
}
