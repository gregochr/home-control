package org.gregochr.home.sonos.upnp.link;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.gregochr.home.platform.core.liveness.Liveness;

/**
 * The link's own liveness ({@code sonos-link}): the scheduler records each tick, and the check fails if none came
 * in a while.
 */
final class LinkLiveness {

    private final Clock clock;
    private final Duration window;
    private final AtomicReference<Instant> lastTick;

    LinkLiveness(Clock clock, Duration window) {
        this.clock = clock;
        this.window = window;
        this.lastTick = new AtomicReference<>(clock.instant());
    }

    void tick() {
        lastTick.set(clock.instant());
    }

    Liveness check() {
        return Duration.between(lastTick.get(), clock.instant()).compareTo(window) > 0
            ? Liveness.failing("the link scheduler has not ticked within " + window) : Liveness.OK;
    }
}
