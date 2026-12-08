package org.gregochr.home.deck.config;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.deck.deck.UnresolvedKeys;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.springframework.context.SmartLifecycle;

/**
 * Starts the two stream loops (and the once-a-second check for unresolved keys) when the application is up, and
 * stops them first on shutdown: the highest phase stops before everything below it, which is where 5b's pusher
 * sends its final push.
 */
final class StreamLifecycle implements SmartLifecycle {

    private static final Duration CHECK_PERIOD = Duration.ofSeconds(1);

    private final DeckStreams streams;
    private final UnresolvedKeys unresolved;
    private final Scheduler scheduler;
    private final AtomicBoolean running = new AtomicBoolean();
    private ScheduledHandle check;

    StreamLifecycle(DeckStreams streams, UnresolvedKeys unresolved, Scheduler scheduler) {
        this.streams = streams;
        this.unresolved = unresolved;
        this.scheduler = scheduler;
    }

    @Override
    public synchronized void start() {
        check = scheduler.scheduleAtFixedRate(unresolved::evaluate, CHECK_PERIOD, CHECK_PERIOD);
        for (ServiceName service : ServiceName.values()) {
            streams.loop(service).start();
        }
        running.set(true);
    }

    @Override
    public synchronized void stop() {
        running.set(false);
        if (check != null) {
            check.cancel();
        }
        for (ServiceName service : ServiceName.values()) {
            streams.loop(service).requestStop();
        }
        for (ServiceName service : ServiceName.values()) {
            streams.loop(service).close();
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
