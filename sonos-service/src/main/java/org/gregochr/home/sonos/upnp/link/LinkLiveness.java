package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.time.Deadline;

/**
 * The link's own liveness ({@code sonos-link}): the scheduler records each tick, and the check fails if none came
 * in a while. The window is measured on the monotonic ticker, so a step of the wall clock can neither fail the
 * check nor hide a scheduler that has stopped.
 */
final class LinkLiveness {

    private final LongSupplier ticker;
    private final Duration window;
    private final AtomicReference<Deadline> due;

    LinkLiveness(LongSupplier ticker, Duration window) {
        this.ticker = ticker;
        this.window = window;
        this.due = new AtomicReference<>(Deadline.after(ticker, window));
    }

    void tick() {
        due.set(Deadline.after(ticker, window));
    }

    Liveness check() {
        return due.get().remainingNanos() < 0
            ? Liveness.failing("the link scheduler has not ticked within " + window) : Liveness.OK;
    }
}
