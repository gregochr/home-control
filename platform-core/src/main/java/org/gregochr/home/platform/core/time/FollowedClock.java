package org.gregochr.home.platform.core.time;

import java.util.function.LongSupplier;

/**
 * A clock that hands out one ticker that follows it (the readings are its epoch nanoseconds), so that
 * {@link Ticker#forClock} returns the same ticker every time and deadlines made on it can be compared and
 * recognised. Only clocks of tests implement it; the system clock has the system ticker.
 */
public interface FollowedClock {

    /**
     * Returns the clock's one following ticker, made with {@link Ticker#following}.
     *
     * @return the same instance on every call
     */
    LongSupplier followingTicker();
}
