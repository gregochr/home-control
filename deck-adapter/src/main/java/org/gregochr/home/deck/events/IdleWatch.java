package org.gregochr.home.deck.events;

import java.time.Duration;

import org.gregochr.home.platform.core.time.ScheduledHandle;

/**
 * Closes a connection that has gone quiet. Every received line, event or comment, is activity; a check every
 * {@code idleCheckPeriod} compares the clock with the last activity and calls the callback once the silence has
 * lasted the idle timeout (45 s, three heartbeats).
 */
final class IdleWatch {

    private final StreamEnvironment environment;
    private final Freshness freshness;
    private final StreamSettings settings;

    IdleWatch(StreamEnvironment environment, Freshness freshness, StreamSettings settings) {
        this.environment = environment;
        this.freshness = freshness;
        this.settings = settings;
    }

    /**
     * Starts checking.
     *
     * @param onIdle what to do when the connection has been silent for the idle timeout
     * @return a handle that stops the checks
     */
    ScheduledHandle start(Runnable onIdle) {
        return environment.scheduler().scheduleAtFixedRate(() -> {
            Duration age = freshness.activityAge(environment.clock().instant());
            if (age != null && age.compareTo(settings.idleTimeout()) >= 0) {
                onIdle.run();
            }
        }, settings.idleCheckPeriod(), settings.idleCheckPeriod());
    }
}
