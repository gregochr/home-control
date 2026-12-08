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
 * becomes one trailing resynchronisation, run when the window ends, however many requests arrive meanwhile.
 */
final class ResyncThrottle {

    private final Clock clock;
    private final Scheduler scheduler;
    private final Executor executor;
    private final Duration interval;
    private final Runnable action;
    private Instant last;
    private boolean trailing;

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
        boolean now = false;
        synchronized (this) {
            Instant at = clock.instant();
            if (last == null || !at.isBefore(last.plus(interval))) {
                last = at;
                now = true;
            } else if (!trailing) {
                trailing = true;
                wait = Duration.between(at, last.plus(interval));
            }
        }
        if (now) {
            action.run();
        } else if (wait != null) {
            scheduler.schedule(() -> executor.execute(this::trail), wait);
        }
    }

    private void trail() {
        synchronized (this) {
            trailing = false;
            last = clock.instant();
        }
        action.run();
    }
}
