package org.gregochr.home.music.config;

import org.gregochr.home.music.apple.AppleMusic;
import org.springframework.context.SmartLifecycle;

/**
 * Starts looking names up when the application is up, and stops <strong>before</strong> the command queues shut down,
 * since a name that arrives is reported. Stopping also lets go of searches waiting for a turn.
 */
final class AppleLifecycle implements SmartLifecycle {

    private final AppleMusic apple;
    private final Runnable namesChanged;
    private volatile boolean running;

    AppleLifecycle(AppleMusic apple, Runnable namesChanged) {
        this.apple = apple;
        this.namesChanged = namesChanged;
    }

    @Override
    public void start() {
        apple.start(namesChanged);
        running = true;
    }

    @Override
    public void stop() {
        running = false;
        apple.stop();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
