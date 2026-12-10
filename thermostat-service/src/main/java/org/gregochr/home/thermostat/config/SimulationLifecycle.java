package org.gregochr.home.thermostat.config;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.thermostat.device.SimulatedThermostat;
import org.springframework.context.SmartLifecycle;

/**
 * Runs the simulation's steps while the application is up. Its bean {@code @DependsOn} the platform's
 * {@code serviceLifecycle}, so it starts after the queues' workers and stops before the queues shut down.
 */
final class SimulationLifecycle implements SmartLifecycle {

    private final SimulatedThermostat device;
    private final Scheduler scheduler;
    private final Duration tick;
    private final AtomicReference<ScheduledHandle> handle = new AtomicReference<>();

    SimulationLifecycle(SimulatedThermostat device, Scheduler scheduler, Duration tick) {
        this.device = device;
        this.scheduler = scheduler;
        this.tick = tick;
    }

    @Override
    public void start() {
        handle.set(scheduler.scheduleAtFixedRate(device::tick, tick, tick));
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

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
