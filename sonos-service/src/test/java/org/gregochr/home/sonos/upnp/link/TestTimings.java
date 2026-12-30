package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.TestPatience;

/** Link timings for tests: the production values, with the few a test needs to be short. */
public final class TestTimings {

    private TestTimings() {
    }

    /** Production values, with a generous call limit (a real network call on loopback must not hit it). */
    static LinkTimings normal() {
        return of(TestPatience.SOCKET, Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(5));
    }

    /** Production values except for the four that tests shorten. */
    public static LinkTimings of(Duration callTimeout, Duration shutdownBudget, Duration backoffMin,
            Duration backoffMax) {
        return new LinkTimings(3, Duration.ofMillis(500), Duration.ofMillis(3500), Duration.ofSeconds(5),
            Duration.ofSeconds(5), Duration.ofMinutes(5), callTimeout, Duration.ofSeconds(5), Duration.ofSeconds(60),
            Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofSeconds(10), backoffMin, backoffMax, 0.8,
            shutdownBudget, 16, 32, 256 * 1024, Duration.ofMinutes(3), 3, Duration.ofSeconds(1),
            Duration.ofMillis(3500));
    }

    /**
     * Production values except for a short probe deadline: a silent check takes it in real time, and one that
     * answers late under load is only another silence.
     */
    static LinkTimings checking(Duration probeTimeout) {
        return new LinkTimings(3, Duration.ofMillis(500), Duration.ofMillis(3500), Duration.ofSeconds(5),
            Duration.ofSeconds(5), Duration.ofMinutes(5), TestPatience.SOCKET, probeTimeout, Duration.ofSeconds(60),
            Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(1),
            Duration.ofMinutes(5), 0.8, Duration.ofSeconds(2), 16, 32, 256 * 1024, Duration.ofMinutes(3),
            3, Duration.ofSeconds(1), Duration.ofMillis(3500));
    }

    /** Production values with the rediscovery wait bounds changed. */
    static LinkTimings rediscovery(Duration min, Duration max) {
        return new LinkTimings(3, Duration.ofMillis(500), Duration.ofMillis(3500), Duration.ofSeconds(20), min, max,
            TestPatience.SOCKET, Duration.ofSeconds(5), Duration.ofSeconds(60), Duration.ofMinutes(5),
            Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(1), Duration.ofMinutes(5), 0.8,
            Duration.ofSeconds(2), 16, 32, 256 * 1024, Duration.ofMinutes(3), 3, Duration.ofSeconds(1),
            Duration.ofMillis(3500));
    }

    /** Production values except for a short probe deadline, and a call limit as short. */
    static LinkTimings probing(Duration probeTimeout) {
        return new LinkTimings(3, Duration.ofMillis(500), Duration.ofMillis(3500), Duration.ofSeconds(5),
            Duration.ofSeconds(5), Duration.ofMinutes(5), probeTimeout, probeTimeout, Duration.ofSeconds(60),
            Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(1),
            Duration.ofMinutes(5), 0.8, Duration.ofSeconds(2), 16, 32, 256 * 1024, Duration.ofMinutes(3),
            3, Duration.ofSeconds(1), Duration.ofMillis(3500));
    }
}
