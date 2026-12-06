package org.gregochr.home.hue.bridge;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.time.ScheduledHandle;

/**
 * Everything that keeps the cache and the status current: the event-stream loop, the liveness probe and
 * reconciliation. {@link #close()} stops all three; step 3b calls it before the command queues drain, since they
 * only feed state.
 */
public final class BridgeMonitor implements AutoCloseable {

    private final EventStreamLoop loop;
    private final BridgeProbe probe;
    private final Reconciler reconciler;
    private final MonitorEnvironment environment;
    private final MonitorSettings settings;
    private final List<ScheduledHandle> handles = new ArrayList<>();

    /**
     * Creates the monitor, and registers the loop's liveness check. Nothing runs until {@link #start()}.
     *
     * @param client the bridge client
     * @param cache the cache to keep
     * @param health the status component; it is told every result and can force a reconnect
     * @param settings the loop's settings and the probe and reconciliation periods
     * @param environment the clock, waiter, jitter source, scheduler and liveness registry
     */
    public BridgeMonitor(BridgeClient client, BridgeCache cache, BridgeHealth health, MonitorSettings settings,
            MonitorEnvironment environment) {
        this.loop = new EventStreamLoop(client, cache, health, settings.stream(), environment);
        this.probe = new BridgeProbe(client, health);
        this.reconciler = new Reconciler(client, cache, health);
        this.environment = environment;
        this.settings = settings;
    }

    EventStreamLoop loop() {
        return loop;
    }

    /** Starts the event-stream loop, and schedules the probe and reconciliation, each first after one period. */
    public synchronized void start() {
        loop.start();
        handles.add(environment.scheduler().scheduleAtFixedRate(probe, settings.probePeriod(),
            settings.probePeriod()));
        handles.add(environment.scheduler().scheduleAtFixedRate(reconciler, settings.reconcilePeriod(),
            settings.reconcilePeriod()));
    }

    /** Cancels the probe and reconciliation, then stops the loop and waits for its thread. */
    @Override
    public synchronized void close() {
        handles.forEach(ScheduledHandle::cancel);
        handles.clear();
        loop.close();
    }
}
