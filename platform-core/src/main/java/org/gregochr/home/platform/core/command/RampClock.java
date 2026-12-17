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

    /**
     * When a ramp starts.
     *
     * @param startAt the instant, on the wall clock, for the ramp member of the state
     * @param startTick the same moment as a reading of the ticker
     */
    public record Start(Instant startAt, long startTick) {
    }

    private RampClock() {
    }

    /**
     * Resolves when a ramp starts: at the instant the client asked for, or now if it asked for none.
     *
     * @param context the executing command's context, which holds the clock and the ticker
     * @param requested the client's {@code startAt}, or null to start now
     * @return the start, as an instant and as a ticker reading
     */
    public static Start start(ExecutionContext context, Instant requested) {
        Instant startAt = requested != null ? requested : context.clock().instant();
        return new Start(startAt, startTick(context, startAt));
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
