package org.gregochr.home.sonos.upnp.link;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A counter per (player, service), bumped on every NOTIFY that is applied. A full read captures it when it starts and
 * discards its result if it has moved when the read ends, so a read never overwrites a newer event.
 */
final class AppliedCounters {

    private final Map<LinkKey, AtomicLong> counters = new ConcurrentHashMap<>();

    long get(LinkKey key) {
        AtomicLong counter = counters.get(key);
        return counter == null ? 0 : counter.get();
    }

    void bump(LinkKey key) {
        counters.computeIfAbsent(key, k -> new AtomicLong()).incrementAndGet();
    }
}
