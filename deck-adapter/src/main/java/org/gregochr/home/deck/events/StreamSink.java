package org.gregochr.home.deck.events;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import org.gregochr.home.platform.core.sse.SseBodySubscriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads one connection's events: it decodes each payload, hands the envelope to the {@link StreamApplier} tagged
 * with the connection's generation, and tells the {@link StreamSession} about activity, catching up and protocol
 * errors. Anything delivered after the session has finished is ignored. Nothing here logs a payload, only its size.
 */
final class StreamSink implements SseBodySubscriber.Handler {

    private static final Logger LOG = LoggerFactory.getLogger(StreamSink.class);

    private final ServiceName service;
    private final long generation;
    private final boolean resumed;
    private final StreamApplier applier;
    private final EnvelopeDecoder decoder;
    private final StreamSession session;

    StreamSink(ServiceName service, long generation, boolean resumed, StreamApplier applier,
            EnvelopeDecoder decoder, StreamSession session) {
        this.service = service;
        this.generation = generation;
        this.resumed = resumed;
        this.applier = applier;
        this.decoder = decoder;
        this.session = session;
    }

    @Override
    public void event(String id, String data) {
        deliver(() -> {
            session.activity();
            Optional<Envelope> envelope = decoder.decode(data);
            if (envelope.isEmpty()) {
                broken("a payload of " + data.getBytes(StandardCharsets.UTF_8).length + " bytes could not be read");
                return;
            }
            StreamApplier.Result result = applier.apply(generation, envelope.get(), id);
            if (result == StreamApplier.Result.SNAPSHOT) {
                session.caughtUp();
            } else if (result.protocolError()) {
                session.finish(StreamSession.End.PROTOCOL_ERROR, "protocol-error");
                LOG.warn("The {} stream broke its sequence: {}", service.wire(), result);
            }
        });
    }

    @Override
    public void comment(String text) {
        deliver(() -> {
            session.activity();
            if (resumed) {
                session.caughtUp();
            }
        });
    }

    @Override
    public void tooLarge(long bytes) {
        deliver(() -> {
            session.activity();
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
        applier.sequenceBroken(generation);
        session.finish(StreamSession.End.PROTOCOL_ERROR, "protocol-error");
        LOG.warn("The {} stream broke its sequence: {}", service.wire(), what);
    }
}
