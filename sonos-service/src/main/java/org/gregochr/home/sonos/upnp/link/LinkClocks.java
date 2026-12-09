package org.gregochr.home.sonos.upnp.link;

import java.time.Clock;
import java.util.Objects;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * The two time sources the link works to, kept together: the wall clock, which says what time it is (the link reads
 * it only for the wall-clock half of a subscription {@link Lease}, which a suspended host would otherwise outlast),
 * and the monotonic ticker, which every call deadline, timer, window and lease is measured on. A {@link Deadline}
 * must be on the same ticker instance as the commands' deadlines, so the ticker is the platform's one bean and is
 * never made again from the clock.
 *
 * @param clock the platform's wall clock
 * @param ticker the platform's monotonic source
 */
public record LinkClocks(Clock clock, LongSupplier ticker) {

    /**
     * Checks both parts.
     *
     * @throws NullPointerException if the clock or the ticker is null
     */
    public LinkClocks {
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(ticker, "ticker");
    }
}
