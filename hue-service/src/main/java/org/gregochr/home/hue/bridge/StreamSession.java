package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.List;
import java.util.function.LongSupplier;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * One connection of the event stream, from open to close (PLAN 6.3): open the stream and buffer its events, read
 * everything through the limiter, check the bridge's identity and replace the cache with the read and the buffered
 * events, and only then report caught up; after that apply live events as they arrive. {@link #run()} returns
 * when the connection is over, and says why.
 */
final class StreamSession {

    /** Why a connection ended. */
    enum End {

        /** It failed or dropped: reconnect after the backoff. */
        RETRY,

        /** A hard failure forced a reconnect: reconnect at once. */
        RECONNECT_NOW,

        /** The loop was stopped. */
        STOPPED
    }

    private static final Logger LOG = LoggerFactory.getLogger(StreamSession.class);

    private final BridgeClient client;
    private final BridgeCache cache;
    private final BridgeHealth health;
    private final StreamControl control;
    private final LongSupplier ticker;
    private final Duration progressSlice;
    private final EventBuffer buffer;
    private final EventStreamSubscriber subscriber;
    private volatile long caughtUpTick;
    private volatile boolean caughtUp;
    /** The connection this session is, as the health counts them. */
    private long connection;

    StreamSession(BridgeClient client, BridgeCache cache, BridgeHealth health, StreamControl control,
            MonitorEnvironment environment, StreamSettings settings) {
        this.client = client;
        this.cache = cache;
        this.health = health;
        this.control = control;
        this.ticker = environment.ticker();
        this.progressSlice = settings.progressSlice();
        this.buffer = new EventBuffer(settings.bufferSize(), environment.waiter());
        this.subscriber = new EventStreamSubscriber(buffer, client.maxEventBytes());
    }

    /** Whether this connection caught up and has been caught up for at least the given time since. */
    boolean stayedCaughtUp(Duration atLeast) {
        return caughtUp && ticker.getAsLong() - caughtUpTick - Ticker.nanos(atLeast) >= 0;
    }

    /** Waits, in real time, for {@code count} events to be buffered. For tests. */
    boolean awaitBuffered(int count, Duration patience) throws InterruptedException {
        return buffer.awaitSize(count, patience);
    }

    /** Waits, in real time, for the stream to end. For tests. */
    boolean awaitEnded(Duration patience) throws InterruptedException {
        return buffer.awaitEnded(patience);
    }

    End run() throws InterruptedException {
        // Cleared before the count is read: a reconnect forced between the two is then either still to be acted on or
        // already counted, and never thrown away while this session goes on to refuse its own read.
        control.takeForced();
        connection = health.connection();
        control.touch();
        control.attach(() -> {
            subscriber.cancel();
            buffer.wake();
        });
        try {
            return connect();
        } finally {
            health.streamLost();
            control.detach();
            subscriber.cancel();
        }
    }

    private End connect() throws InterruptedException {
        BridgeResult<JsonNode> opened = client.streamOpener().open(subscriber);
        health.record(opened);
        if (!(opened instanceof Ok<JsonNode>)) {
            return End.RETRY;
        }
        End interrupted = interrupted();
        if (interrupted != null) {
            return interrupted;
        }
        End resynced = resync();
        return resynced == null ? follow() : resynced;
    }

    /** Reads everything and catches up. Returns why the connection must end, or null once it has caught up. */
    private End resync() throws InterruptedException {
        // a loss from here on may be of something the read does not have; a new connection follows every loss
        long losses = health.losses();
        BridgeResult<JsonNode> read = client.getAll(client.backgroundDeadline());
        End interrupted = interrupted();
        if (interrupted != null) {
            return interrupted;
        }
        if (!(read instanceof Ok<JsonNode> ok)) {
            health.record(read);
            return End.RETRY;
        }
        EventBuffer.Drained drained = buffer.drain();
        if (drained.overflowed() || drained.ended()) {
            return lost(drained);
        }
        if (cache.replace(ok.body(), drained.events()) == CacheUpdate.IDENTITY_MISMATCH) {
            LOG.warn("The bridge that answered is not the configured bridge; the cache was kept");
            health.identityMismatch();
            return End.RETRY;
        }
        if (!health.caughtUp(cache::current, connection, losses, this::noteCaughtUp)) {
            // the cache holds what was read, so it is shown; the loss that ended the connection keeps it from being
            // stood by
            health.cacheChanged(cache::current);
            End ended = interrupted();
            return ended != null ? ended : End.RETRY;
        }
        LOG.info("The Hue event stream has caught up");
        return null;
    }

    private void noteCaughtUp() {
        caughtUpTick = ticker.getAsLong();
        caughtUp = true;
        control.disarmStale();
    }

    private End follow() throws InterruptedException {
        while (true) {
            End interrupted = interrupted();
            if (interrupted != null) {
                return interrupted;
            }
            control.touch();
            buffer.awaitChange(Deadline.after(ticker, progressSlice));
            EventBuffer.Drained drained = buffer.drain();
            if (!drained.events().isEmpty()) {
                applyBatch(drained.events());
            }
            if (drained.overflowed() || drained.ended()) {
                return lost(drained);
            }
        }
    }

    private void applyBatch(List<CacheEvent> events) {
        long before = cache.version();
        cache.apply(events);
        if (cache.version() != before) {
            health.cacheChanged(cache::current);
        }
    }

    /**
     * The stream is gone. If the loop itself closed it (a stop or a forced reconnect) that is the reason, and the
     * close is not a failure of the bridge; otherwise the buffer says what happened.
     */
    private End lost(EventBuffer.Drained drained) {
        End interrupted = interrupted();
        if (interrupted != null) {
            return interrupted;
        }
        if (drained.overflowed()) {
            LOG.warn("The event buffer overflowed; starting over");
        } else {
            recordEnd(drained);
        }
        return End.RETRY;
    }

    private void recordEnd(EventBuffer.Drained drained) {
        if (drained.cause() == null) {
            LOG.info("The Hue event stream was closed by the bridge");
        } else {
            health.record(FailureMapper.map(drained.cause(), true));
        }
    }

    private End interrupted() {
        if (control.stopped()) {
            return End.STOPPED;
        }
        return control.takeForced() ? End.RECONNECT_NOW : null;
    }
}
