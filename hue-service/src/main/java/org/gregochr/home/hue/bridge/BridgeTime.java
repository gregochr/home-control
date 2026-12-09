package org.gregochr.home.hue.bridge;

import java.time.Clock;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.time.Waiter;

/**
 * What the bridge client takes from its surroundings, so a test can supply manual time: the wall clock (only for the
 * dates a certificate is checked against), the monotonic ticker every deadline and every elapsed time is measured
 * on, how the client waits between 429 retries, and the jitter source for the 429 backoff.
 *
 * @param clock the wall clock, for certificate validity only
 * @param ticker the monotonic source of every deadline; the same instance the command deadlines are measured on
 * @param waiter how the client waits between 429 retries
 * @param random the jitter source for 429 backoff
 */
public record BridgeTime(Clock clock, LongSupplier ticker, Waiter waiter, RandomGenerator random) {

    /**
     * Checks that nothing is missing.
     *
     * @param clock the wall clock
     * @param ticker the monotonic ticker
     * @param waiter the waiter
     * @param random the jitter source
     */
    public BridgeTime {
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(ticker, "ticker");
        Objects.requireNonNull(waiter, "waiter");
        Objects.requireNonNull(random, "random");
    }
}
