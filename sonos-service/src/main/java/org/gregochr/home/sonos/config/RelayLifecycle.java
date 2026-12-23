package org.gregochr.home.sonos.config;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.command.RelaySupervisor;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the relay and its once-a-second tick. It stops before the link and the command queues, and queues the reloads
 * that hand every room back to its station: the queues' own drain runs them, so the whole stop has that one limit. The
 * relay is closed after the drain, by {@link RelayClose} (docs/STEP-11.md 3.5).
 */
final class RelayLifecycle implements SmartLifecycle {

    static final Duration TICK = Duration.ofSeconds(1);
    /** The longest shutdown waits for relay addresses already being sent to finish. */
    static final Duration SENDS_UNDER_WAY = Duration.ofSeconds(2);

    private final RelayRuntime runtime;
    private final RelayDirectory directory;
    private final RelaySupervisor supervisor;
    private final Scheduler scheduler;
    private final Executor executor;
    private final AtomicBoolean running = new AtomicBoolean();
    private ScheduledHandle ticking;

    RelayLifecycle(RelayRuntime runtime, RelayDirectory directory, RelaySupervisor supervisor, Scheduler scheduler,
                   Executor executor) {
        this.runtime = runtime;
        this.directory = directory;
        this.supervisor = supervisor;
        this.scheduler = scheduler;
        this.executor = executor;
    }

    @Override
    public void start() {
        runtime.start(directory);
        // The tick runs with the relay off too: it recovers rooms left holding a relay address.
        ticking = scheduler.scheduleAtFixedRate(() -> executor.execute(supervisor::tick), TICK, TICK);
        running.set(true);
    }

    @Override
    public void stop() {
        running.set(false);
        if (ticking != null) {
            ticking.cancel();
        }
        try {
            supervisor.giveBack(SENDS_UNDER_WAY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
