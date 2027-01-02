package org.gregochr.home.platform.client.follow;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;

import org.gregochr.home.platform.core.sse.SseBodySubscriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads one connection's events: it reads each payload's header, hands the event to the {@link StreamOrder} tagged
 * with the connection's generation, and tells the {@link StreamSession} about activity, catching up and protocol
 * errors. Anything delivered after the session has finished is ignored. Nothing here logs a payload, only its size.
 */
final class StreamSink implements SseBodySubscriber.Handler {

    private static final Logger LOG = LoggerFactory.getLogger(StreamSink.class);

    private static final String TIME_WORD = "ts ";

    private final String service;
    private final long generation;
    private final boolean resumed;
    private final StreamOrder order;
    private final EventReader reader;
    private final StreamSession session;

    StreamSink(String service, long generation, boolean resumed, StreamOrder order, EventReader reader,
            StreamSession session) {
        this.service = service;
        this.generation = generation;
        this.resumed = resumed;
        this.order = order;
        this.reader = reader;
        this.session = session;
    }

    @Override
    public void event(String id, String data) {
        deliver(() -> {
            long arrived = session.arrived();
            Optional<StreamEvent> event = reader.read(data, id);
            if (event.isEmpty()) {
                broken("a payload of " + data.getBytes(StandardCharsets.UTF_8).length + " bytes could not be read");
                return;
            }
            StreamOrder.Delivery delivery = order.apply(generation, event.get());
            // Caught up before the handler's afterwards, so whoever it tells of a snapshot never reads "syncing".
            if (delivery.result() == StreamOrder.Result.SNAPSHOT) {
                session.caughtUp();
            }
            delivery.afterwards().run();
            if (delivery.result() == StreamOrder.Result.SKIPPED) {
                session.finish(StreamSession.End.SKIPPED, "unusable-event");
            }
            if (delivery.result().protocolError()) {
                session.finish(StreamSession.End.PROTOCOL_ERROR, "protocol-error");
                LOG.warn("The {} stream broke its sequence: {}", service, delivery.result());
            }
            // Last, so that a handling that threw is not counted.
            if (delivery.result().good()) {
                session.good(arrived);
            }
        });
    }

    @Override
    public void comment(String text) {
        deliver(() -> {
            long arrived = session.arrived();
            if (resumed) {
                session.caughtUp();
            }
            order.heartbeat(generation);
            time(text).ifPresent(upTo -> order.heardUpTo(generation, upTo));
            session.good(arrived);
        });
    }

    /** The time of a {@code ts} comment, with or without the space after the colon; empty for any other comment. */
    private static Optional<Instant> time(String comment) {
        String words = comment.startsWith(" ") ? comment.substring(1) : comment;
        if (!words.startsWith(TIME_WORD)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(words.substring(TIME_WORD.length())));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    @Override
    public void tooLarge(long bytes) {
        deliver(() -> {
            session.arrived();
            broken("a payload of " + bytes + " bytes is over the size limit");
        });
    }

    private void deliver(Runnable body) {
        boolean live = session.enter();
        try {
            if (live) {
                body.run();
            }
        } finally {
            session.exit();
        }
    }

    @Override
    public boolean shouldContinue() {
        return !session.finished();
    }

    @Override
    public void onFailure(Throwable failure) {
        session.enter();
        try {
            session.finish(StreamSession.End.FAILED, StreamSession.kind(failure));
        } finally {
            session.exit();
        }
    }

    @Override
    public void onComplete() {
        session.enter();
        try {
            session.finish(StreamSession.End.SERVER_CLOSED, "closed-by-service");
        } finally {
            session.exit();
        }
    }

    private void broken(String what) {
        try {
            order.sequenceBroken(generation);
        } finally {
            // Also when the handler's unreadable() throws: the sequence is broken whatever it says.
            session.finish(StreamSession.End.PROTOCOL_ERROR, "protocol-error");
        }
        LOG.warn("The {} stream broke its sequence: {}", service, what);
    }
}
