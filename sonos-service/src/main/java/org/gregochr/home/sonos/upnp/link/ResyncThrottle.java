package org.gregochr.home.sonos.upnp.link;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executor;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * Spaces out the resynchronisations a listener-queue overflow asks for. The reads a resynchronisation makes can
 * themselves overflow a queue that is stuck, and every overflow would then start another full read of the whole
 * household. At most one resynchronisation runs per {@code interval}; a request inside the window is not lost but
 * becomes one trailing resynchronisation, run when the window ends, however many requests arrive meanwhile. A
 * request that finds the window over before the trailing run has started runs at once and cancels the trailing run.
 */
final class ResyncThrottle {

    private final Clock clock;
    private final Scheduler scheduler;
    private final Executor executor;
    private final Duration interval;
    private final Runnable action;
    private Instant last;
    private boolean trailing;
    private long epoch;

    ResyncThrottle(Clock clock, Scheduler scheduler, Executor executor, Duration interval, Runnable action) {
        this.clock = clock;
        this.scheduler = scheduler;
        this.executor = executor;
        this.interval = interval;
        this.action = action;
    }

    /** Asks for a resynchronisation: it runs now if the last one is old enough, else once when the window ends. */
    void request() {
        Duration wait = null;
        long scheduledFor = 0;
        boolean now = false;
        synchronized (this) {
            Instant at = clock.instant();
            if (last == null || !at.isBefore(last.plus(interval))) {
                last = at;
                now = true;
                // A trailing run still waiting to start is made redundant by this one.
                trailing = false;
                epoch++;
            } else if (!trailing) {
                trailing = true;
                scheduledFor = epoch;
                wait = Duration.between(at, last.plus(interval));
            }
        }
        if (now) {
            action.run();
        } else if (wait != null) {
            long forEpoch = scheduledFor;
            scheduler.schedule(() -> executor.execute(() -> trail(forEpoch)), wait);
        }
    }

    private void trail(long forEpoch) {
        synchronized (this) {
            if (forEpoch != epoch) {
                return;
            }
            trailing = false;
            last = clock.instant();
        }
        action.run();
    }
}
