package org.gregochr.home.hue.bridge;

import java.time.Duration;

/**
 * How long a test waits, in real time, for another thread before it gives up. A passing test never waits this
 * long. The mutation-testing profile sets {@code home.test.patience} (seconds) low, so a mutant that makes a
 * thread hang is killed in seconds instead of timing out.
 */
final class TestPatience {

    /** The patience: the {@code home.test.patience} system property in seconds, default 20. */
    static final Duration PATIENCE = Duration.ofSeconds(Long.getLong("home.test.patience", 20L));

    /** The same, in seconds, for the APIs that take a count and a unit. */
    static final long SECONDS = PATIENCE.toSeconds();

    private TestPatience() {
    }
}
