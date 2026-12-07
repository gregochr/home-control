package org.gregochr.home.sonos.config;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.springframework.context.SmartLifecycle;

/**
 * Starts discovery, the NOTIFY listener and the favourites poll when the application is up, and stops the link's own
 * periodic work <strong>before</strong> the command queues drain, since it only feeds state. The unsubscribes follow
 * in {@link LinkShutdown}, once the queues have drained (STEP-4, "Shutdown").
 *
 * <p>Its bean {@code @DependsOn} the platform's {@code serviceLifecycle}, which starts and stops the queues: Spring
 * starts what a lifecycle depends on first and stops its dependents first.
 */
final class LinkLifecycle implements SmartLifecycle {

    private final SonosLink link;
    private final FavouritesCache favourites;
    private final Scheduler scheduler;
    private final Duration favouritesRefresh;
    private final AtomicBoolean running = new AtomicBoolean();

    LinkLifecycle(SonosLink link, FavouritesCache favourites, Scheduler scheduler, Duration favouritesRefresh) {
        this.link = link;
        this.favourites = favourites;
        this.scheduler = scheduler;
        this.favouritesRefresh = favouritesRefresh;
    }

    @Override
    public void start() {
        link.start();
        favourites.start(scheduler, favouritesRefresh);
        running.set(true);
    }

    @Override
    public void stop() {
        running.set(false);
        favourites.stop();
        link.stopScheduling();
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
