package org.gregochr.home.sonos.config;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.context.SmartLifecycle;

/**
 * Closes the relay one phase after the command queues have drained, so that rooms are still being served while their
 * hand-back waits its turn.
 */
final class RelayClose implements SmartLifecycle {

    private final RelayRuntime runtime;
    private final AtomicBoolean running = new AtomicBoolean();

    RelayClose(RelayRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    public void start() {
        running.set(true);
    }

    @Override
    public void stop() {
        running.set(false);
        runtime.close();
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 1;
    }
}
