package org.gregochr.home.hue.bridge;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.FollowedClock;

/**
 * A clock that reads a {@link ManualClock} and, the first time it is read at or after a trigger moment, moves the
 * manual clock on by a set amount straight after returning that reading. It puts time passing between two reads in
 * the code under test, which a test cannot otherwise do on manual time. Deadlines made for it (the wall-clock waits)
 * do not read it: they are timed on the base clock's following ticker.
 */
final class ArmedClock extends Clock implements FollowedClock {

    private final ManualClock base;
    private final Instant trigger;
    private final Duration jump;
    private boolean fired;

    ArmedClock(ManualClock base, Instant trigger, Duration jump) {
        this.base = base;
        this.trigger = trigger;
        this.jump = jump;
    }

    @Override
    public synchronized Instant instant() {
        Instant now = base.instant();
        if (!fired && !now.isBefore(trigger)) {
            fired = true;
            base.advance(jump);
        }
        return now;
    }

    /** Waits are timed on the base clock's own follower, so a waiter on the base clock recognises them. */
    @Override
    public LongSupplier followingTicker() {
        return base.followingTicker();
    }

    @Override
    public ZoneId getZone() {
        return base.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return base.withZone(zone);
    }
}
