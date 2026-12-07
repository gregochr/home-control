package org.gregochr.home.sonos.config;

import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.springframework.context.SmartLifecycle;

/**
 * The second half of the link's shutdown: unsubscribes every subscription and stops the NOTIFY listener. It stops
 * after the queues have drained, so a command that is still running keeps its events, and before the context
 * closes the link. It starts as nothing: {@link LinkLifecycle} starts the link.
 *
 * <p>Spring stops lifecycles from the highest phase down. The queues' lifecycle and {@link LinkLifecycle} are at
 * the highest phase, so this one, one lower, stops after both.
 */
final class LinkShutdown implements SmartLifecycle {

    private final SonosLink link;
    private final AtomicBoolean running = new AtomicBoolean();

    LinkShutdown(SonosLink link) {
        this.link = link;
    }

    @Override
    public void start() {
        running.set(true);
    }

    @Override
    public void stop() {
        running.set(false);
        link.unsubscribeAll();
        link.stopListener();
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
