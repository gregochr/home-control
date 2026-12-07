package org.gregochr.home.hue.bridge;

import java.time.Duration;

/**
 * How long a test waits, in real time, for another thread before it gives up. {@link #PATIENCE} is for pure
 * thread hand-offs, and the mutation-testing profile sets {@code home.test.patience} (seconds) low so that a mutant
 * that makes a thread hang is killed in seconds. Waits that depend on I/O use {@link #NETWORK}.
 */
final class TestPatience {

    /** The patience: the {@code home.test.patience} system property in seconds, default 20. */
    static final Duration PATIENCE = Duration.ofSeconds(Long.getLong("home.test.patience", 20L));

    /** The same, in seconds, for the APIs that take a count and a unit. */
    static final long SECONDS = PATIENCE.toSeconds();

    /**
     * The patience for any wait that depends on the JDK HTTP client, the fake bridge or a thread that does I/O. Those
     * run on threads a loaded runner can starve for seconds (the first TLS exchange in a JVM alone can take three),
     * so this is fixed and the mutation-testing profile does not shorten it. A passing test never waits this long.
     */
    static final Duration NETWORK = Duration.ofSeconds(20);

    /** The same, in seconds. */
    static final long NETWORK_SECONDS = NETWORK.toSeconds();

    private TestPatience() {
    }
}
