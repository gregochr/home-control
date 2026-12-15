package org.gregochr.home.sonos.art;

import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * The most outside fetches a minute across the service (ADR-0032), so it cannot be used to hammer a host: a token
 * bucket on a monotonic ticker, full at the start, refilling evenly. It never waits; beyond the rate the caller
 * answers busy.
 */
final class OutsideRate {

    private static final long MINUTE_NANOS = 60_000_000_000L;

    private final LongSupplier ticker;
    private final long interval;
    private final long capacity;
    private long balance;
    private long last;

    /**
     * Creates the limiter, full.
     *
     * @param ticker a monotonic nanosecond source
     * @param perMinute the most fetches a minute, and the burst allowed
     * @throws IllegalArgumentException if it is below 1
     */
    OutsideRate(LongSupplier ticker, int perMinute) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        if (perMinute < 1) {
            throw new IllegalArgumentException("perMinute must be positive");
        }
        this.interval = MINUTE_NANOS / perMinute;
        this.capacity = interval * perMinute;
        this.balance = capacity;
        this.last = ticker.getAsLong();
    }

    /**
     * Takes one fetch's worth, if there is one.
     *
     * @return true if the fetch may go ahead
     */
    synchronized boolean tryAcquire() {
        if (!hasToken()) {
            return false;
        }
        balance -= interval;
        return true;
    }

    /**
     * Says whether a fetch's worth is there, without taking it, so a request can be refused before it costs a lookup.
     *
     * @return true if {@link #tryAcquire()} would succeed now
     */
    synchronized boolean hasToken() {
        long now = ticker.getAsLong();
        balance = Math.min(capacity, balance + (now - last));
        last = now;
        return balance >= interval;
    }
}
