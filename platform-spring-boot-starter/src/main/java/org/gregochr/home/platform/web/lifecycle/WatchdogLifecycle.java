package org.gregochr.home.platform.web.lifecycle;

import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.liveness.Watchdog;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the {@link Watchdog} when the application is up and stops it first when shutdown begins. Every service
 * and the deck adapter has one: it is part of the always-on auto-configuration.
 */
public final class WatchdogLifecycle implements SmartLifecycle {

    private final Watchdog watchdog;
    private final AtomicReference<ScheduledHandle> handle = new AtomicReference<>();

    /**
     * Creates the lifecycle.
     *
     * @param watchdog the watchdog to run
     */
    public WatchdogLifecycle(Watchdog watchdog) {
        this.watchdog = watchdog;
    }

    @Override
    public void start() {
        if (handle.get() == null) {
            handle.set(watchdog.start());
        }
    }

    @Override
    public void stop() {
        ScheduledHandle running = handle.getAndSet(null);
        if (running != null) {
            running.cancel();
        }
    }

    @Override
    public boolean isRunning() {
        return handle.get() != null;
    }

    /**
     * Runs with the other platform lifecycle, as late as possible on the way up and as early as possible on the
     * way down.
     */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
