package org.gregochr.home.music.config;

import org.gregochr.home.music.library.ListReader;
import org.springframework.context.SmartLifecycle;

/**
 * Starts reading the file when the application is up, and stops <strong>before</strong> the command queues shut down,
 * since a reading registers resources. Its bean depends on the platform's {@code serviceLifecycle}, so Spring starts it
 * after that and stops it first, whatever the two phases say.
 */
final class ListLifecycle implements SmartLifecycle {

    private final ListReader reader;
    private volatile boolean running;

    ListLifecycle(ListReader reader) {
        this.reader = reader;
    }

    @Override
    public void start() {
        reader.start();
        running = true;
    }

    @Override
    public void stop() {
        running = false;
        reader.stop();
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
