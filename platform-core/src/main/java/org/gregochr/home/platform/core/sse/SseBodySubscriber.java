package org.gregochr.home.platform.core.sse;

import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * Reads a server-sent events response body as it arrives and feeds it to an {@link SseParser}. It is the half of a
 * streaming client that every service client needs, so each writes only its own {@link Handler}.
 *
 * <p>Its {@link #getBody()} is complete at once, so the HTTP client's future completes when the headers arrive and
 * the body goes on streaming. It asks for one chunk at a time, and stops asking, and cancels, as soon as the
 * handler's {@link Handler#shouldContinue()} says no. {@link #cancel()} is how the stream is closed: cancelling the
 * body subscription closes the connection; it is safe at any time and as often as wanted, even before the
 * subscription arrives.
 *
 * <p>Anything thrown by the parser or the handler is turned into a cancel plus {@link Handler#onFailure}: the HTTP
 * client would otherwise swallow it and leave the stream dead but open.
 */
public class SseBodySubscriber implements HttpResponse.BodySubscriber<Void> {

    /** What a stream's reader supplies: the parser's sink, plus how the stream ended and when to stop reading. */
    public interface Handler extends SseParser.Sink {

        /**
         * The stream ended with a failure, whether the body failed or the parser or this handler threw. When it
         * was a throw the subscription has already been cancelled.
         *
         * @param failure what went wrong
         */
        void onFailure(Throwable failure);

        /** The server ended the stream cleanly. */
        void onComplete();

        /**
         * Asked after every chunk: whether to read on. Once it answers false the subscription is cancelled and no
         * more is requested.
         *
         * @return true to go on, which is what the default says
         */
        default boolean shouldContinue() {
            return true;
        }
    }

    private final Handler handler;
    private final SseParser parser;
    private volatile Flow.Subscription subscription;
    private volatile boolean cancelled;

    /**
     * Creates a subscriber.
     *
     * @param maxEventBytes the parser's cap on one event
     * @param handler receives events, comments, oversize reports and the end of the stream
     */
    public SseBodySubscriber(long maxEventBytes, Handler handler) {
        this.handler = handler;
        this.parser = new SseParser(maxEventBytes, handler);
    }

    /** Cancels the body subscription, which closes the stream's connection. Safe to call at any time, often. */
    public final void cancel() {
        cancelled = true;
        Flow.Subscription current = subscription;
        if (current != null) {
            current.cancel();
        }
    }

    @Override
    public final void onSubscribe(Flow.Subscription newSubscription) {
        subscription = newSubscription;
        if (cancelled) {
            newSubscription.cancel();
        } else {
            newSubscription.request(1);
        }
    }

    @Override
    public final void onNext(List<ByteBuffer> chunks) {
        try {
            chunks.forEach(parser::feed);
            if (!handler.shouldContinue()) {
                cancel();
                return;
            }
        } catch (RuntimeException | Error e) {
            cancel();
            handler.onFailure(e);
            return;
        }
        if (!cancelled) {
            subscription.request(1);
        }
    }

    @Override
    public final void onError(Throwable failure) {
        handler.onFailure(failure);
    }

    @Override
    public final void onComplete() {
        handler.onComplete();
    }

    @Override
    public final CompletionStage<Void> getBody() {
        return CompletableFuture.completedFuture(null);
    }
}
