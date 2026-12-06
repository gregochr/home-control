package org.gregochr.home.hue.bridge;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

import org.gregochr.home.platform.core.testing.ManualClock;

/**
 * A clock that reads a {@link ManualClock} and, the first time it is read at or after a trigger moment, moves the
 * manual clock on by a set amount straight after returning that reading. It puts time passing between two reads in
 * the code under test, which a test cannot otherwise do on manual time.
 */
final class ArmedClock extends Clock {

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

    @Override
    public ZoneId getZone() {
        return base.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return base.withZone(zone);
    }
}
