package org.gregochr.home.hue.bridge;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.sse.SseBodySubscriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the bridge event stream's body as it arrives: the shared {@link SseBodySubscriber} does the reading, and
 * this decodes each event and hands the cache events to the {@link EventBuffer}. It stops, and cancels, once the
 * buffer has overflowed, and ends the buffer with whatever ends the stream. A malformed payload is logged by size
 * and skipped.
 */
final class EventStreamSubscriber extends SseBodySubscriber {

    private static final Logger LOG = LoggerFactory.getLogger(EventStreamSubscriber.class);

    EventStreamSubscriber(EventBuffer buffer, long maxEventBytes) {
        super(maxEventBytes, new BufferHandler(buffer));
    }

    /** The hue half: decode into the buffer, and end the buffer when the stream ends. */
    private static final class BufferHandler implements SseBodySubscriber.Handler {

        private final EventBuffer buffer;
        private final EventDecoder decoder = new EventDecoder();

        BufferHandler(EventBuffer buffer) {
            this.buffer = buffer;
        }

        @Override
        public void event(String id, String data) {
            Optional<List<CacheEvent>> decoded = decoder.decode(data);
            if (decoded.isEmpty()) {
                LOG.warn("Skipped a malformed event stream payload of {} bytes",
                    data.getBytes(StandardCharsets.UTF_8).length);
            } else if (!decoded.get().isEmpty()) {
                buffer.offer(decoded.get());
            }
        }

        @Override
        public void tooLarge(long bytes) {
            LOG.warn("Skipped an event stream payload of {} bytes: over the size limit", bytes);
        }

        @Override
        public boolean shouldContinue() {
            return !buffer.overflowed();
        }

        @Override
        public void onFailure(Throwable failure) {
            buffer.end(failure);
        }

        @Override
        public void onComplete() {
            buffer.end(null);
        }
    }
}
