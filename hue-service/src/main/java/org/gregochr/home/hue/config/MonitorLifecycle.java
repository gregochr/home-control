package org.gregochr.home.hue.config;

import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the event stream, the liveness probe and reconciliation when the application is up, and stops them
 * <strong>before</strong> the command queues drain, since they only feed state (STEP-3, "Shutdown").
 *
 * <p>Its bean {@code @DependsOn} the platform's {@code serviceLifecycle}, which starts and stops the queues: Spring
 * starts what a lifecycle depends on first and stops its dependents first, so this one starts after the queues'
 * workers and stops before the queues shut down, whatever the two phases say.
 */
final class MonitorLifecycle implements SmartLifecycle {

    private final BridgeMonitor monitor;
    private final AtomicBoolean running = new AtomicBoolean();

    MonitorLifecycle(BridgeMonitor monitor) {
        this.monitor = monitor;
    }

    @Override
    public void start() {
        monitor.start();
        running.set(true);
    }

    @Override
    public void stop() {
        running.set(false);
        monitor.close();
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
