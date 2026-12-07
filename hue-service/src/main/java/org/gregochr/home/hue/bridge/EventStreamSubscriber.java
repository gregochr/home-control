package org.gregochr.home.hue.bridge;

import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the event stream's body as it arrives: it feeds the {@link SseParser}, decodes each event and hands the
 * cache events to the {@link EventBuffer}. It asks for one chunk at a time and stops asking, and cancels, once the
 * buffer has overflowed. {@link #cancel()} is how the stream is closed: cancelling the body subscription closes
 * the connection.
 *
 * <p>Its {@code getBody} is complete at once, so the HTTP client's future completes when the headers arrive and
 * the body goes on streaming. A malformed payload is logged by size and skipped.
 */
final class EventStreamSubscriber implements HttpResponse.BodySubscriber<Void> {

    private static final Logger LOG = LoggerFactory.getLogger(EventStreamSubscriber.class);

    private final EventBuffer buffer;
    private final SseParser parser;
    private final EventDecoder decoder = new EventDecoder();
    private volatile Flow.Subscription subscription;
    private volatile boolean cancelled;

    EventStreamSubscriber(EventBuffer buffer, long maxEventBytes) {
        this.buffer = buffer;
        this.parser = new SseParser(maxEventBytes, new SseParser.Sink() {
            @Override
            public void event(String id, String data) {
                dispatch(data);
            }

            @Override
            public void tooLarge(long bytes) {
                LOG.warn("Skipped an event stream payload of {} bytes: over the size limit", bytes);
            }
        });
    }

    private void dispatch(String data) {
        Optional<List<CacheEvent>> decoded = decoder.decode(data);
        if (decoded.isEmpty()) {
            LOG.warn("Skipped a malformed event stream payload of {} bytes",
                data.getBytes(StandardCharsets.UTF_8).length);
        } else if (!decoded.get().isEmpty()) {
            buffer.offer(decoded.get());
        }
    }

    /** Cancels the body subscription, which closes the stream's connection. Safe to call at any time, often. */
    void cancel() {
        cancelled = true;
        Flow.Subscription current = subscription;
        if (current != null) {
            current.cancel();
        }
    }

    @Override
    public void onSubscribe(Flow.Subscription newSubscription) {
        subscription = newSubscription;
        if (cancelled) {
            newSubscription.cancel();
        } else {
            newSubscription.request(1);
        }
    }

    @Override
    public void onNext(List<ByteBuffer> chunks) {
        try {
            chunks.forEach(parser::feed);
        } catch (RuntimeException | Error e) {
            // The HTTP client would swallow whatever escapes this callback and leave the stream dead but "open":
            // end the buffer with it, so the loop sees the failure and reconnects.
            cancel();
            buffer.end(e);
            return;
        }
        if (buffer.overflowed()) {
            cancel();
        } else if (!cancelled) {
            subscription.request(1);
        }
    }

    @Override
    public void onError(Throwable failure) {
        buffer.end(failure);
    }

    @Override
    public void onComplete() {
        buffer.end(null);
    }

    @Override
    public CompletionStage<Void> getBody() {
        return CompletableFuture.completedFuture(null);
    }
}
