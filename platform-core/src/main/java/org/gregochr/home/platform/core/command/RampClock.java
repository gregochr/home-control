package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.time.Ticker;

/**
 * Turns a wall-clock {@code startAt} into a reading of the ticker, once, in the ramp command's executor (STEP-9 2.3).
 * It is the only place a ramp reads the wall clock: clients read and send wall instants, but every later wait is on
 * the ticker, so a step of the clock never moves a ramp.
 */
public final class RampClock {

    private RampClock() {
    }

    /**
     * Returns the ticker reading at which a ramp starts.
     *
     * @param context the executing command's context, which holds the clock and the ticker
     * @param startAt when the client asked the ramp to start, which may be in the past
     * @return the ticker reading that is {@code startAt} on the wall clock as of now
     */
    public static long startTick(ExecutionContext context, Instant startAt) {
        Instant now = context.clock().instant();
        long tick = context.ticker().getAsLong();
        Duration ahead = Duration.ofSeconds(startAt.getEpochSecond() - now.getEpochSecond(),
            startAt.getNano() - now.getNano());
        return tick + Ticker.nanos(ahead);
    }
}
