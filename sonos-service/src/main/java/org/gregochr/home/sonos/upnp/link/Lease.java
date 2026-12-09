package org.gregochr.home.sonos.upnp.link;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.gregochr.home.platform.core.time.Deadline;

/**
 * When a speaker's subscription lease ends, kept on both clocks (ADR-0025). The speaker counts the lease in real
 * time, including time the host spent suspended; the monotonic ticker (CLOCK_MONOTONIC) stops during a suspend, and
 * the wall clock does not. So the lease counts as ended when <em>either</em> has passed it: a wall-clock step
 * forwards, or a suspend, ends it early (a harmless resubscribe), and a wall-clock step backwards cannot keep a
 * lapsed lease alive, because the ticker has passed it.
 *
 * @param monotonic the end on the monotonic ticker
 * @param wall the end on the wall clock
 */
record Lease(Deadline monotonic, Instant wall) {

    /**
     * Checks both parts.
     *
     * @throws NullPointerException if either is null
     */
    Lease {
        Objects.requireNonNull(monotonic, "monotonic");
        Objects.requireNonNull(wall, "wall");
    }

    /**
     * A lease that ends {@code length} from now on both clocks.
     *
     * @param clocks the link's wall clock and ticker
     * @param length how long the speaker granted
     * @return the lease
     */
    static Lease after(LinkClocks clocks, Duration length) {
        return new Lease(Deadline.after(clocks.ticker(), length), clocks.clock().instant().plus(length));
    }

    /**
     * Whether the lease has ended on either clock: no time is left, so a lease ending exactly now has ended.
     *
     * @param clock the wall clock
     * @return true if the ticker or the wall clock has reached the end
     */
    boolean ended(Clock clock) {
        return monotonic.hasPassed() || !wall.isAfter(clock.instant());
    }

    @Override
    public String toString() {
        return "Lease[wall=" + wall + "]";
    }
}
