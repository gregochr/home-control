package org.gregochr.home.platform.web.sse;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.state.SubscriberSink;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * One client's event stream: the {@link SseEmitter} the controller returns, and the sink the core
 * {@link Subscriber} delivers into.
 *
 * <p>The emitter has no timeout ({@code new SseEmitter()} would fall back to the 30 s async default). Whichever
 * ends the stream first, the client going away (completion, timeout or a failed write) or the subscriber closing
 * (a full queue, a stall, shutdown), closes the other, and the address slot is released exactly once.
 */
public final class SseSession implements SubscriberSink {

    private final SseEmitter emitter = new SseEmitter(0L);
    private final EventCodec codec;
    private final Runnable releaseSlot;
    private final Consumer<SseSession> onClosed;
    private final AtomicBoolean released = new AtomicBoolean();
    private final AtomicReference<Subscriber> subscriber = new AtomicReference<>();
    private final CountDownLatch closed = new CountDownLatch(1);
    private volatile boolean ended;

    SseSession(EventCodec codec, Runnable releaseSlot, Consumer<SseSession> onClosed) {
        this.codec = codec;
        this.releaseSlot = releaseSlot;
        this.onClosed = onClosed;
        emitter.onCompletion(this::clientEnded);
        emitter.onTimeout(this::clientEnded);
        emitter.onError(error -> clientEnded());
    }

    /**
     * Returns the emitter to hand back from the controller.
     *
     * @return the emitter
     */
    public SseEmitter emitter() {
        return emitter;
    }

    /**
     * Connects the core subscriber, once it exists. If the client had already gone, the subscriber is closed.
     *
     * @param registered the subscriber returned by the state store
     */
    public void bind(Subscriber registered) {
        subscriber.set(registered);
        if (ended) {
            registered.close();
        }
    }

    /** Gives up a session whose subscription was refused, releasing its slot. */
    public void abandon() {
        release();
        onClosed.accept(this);
    }

    /**
     * Closes the subscriber, which closes this sink, and waits for that.
     *
     * @param patience the longest to wait for the sink to close
     * @return true if the stream was closed in time
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public boolean shutdown(Duration patience) throws InterruptedException {
        beginShutdown();
        return awaitClosed(patience);
    }

    /** Closes the subscriber (or this sink, if it has none), without waiting. */
    void beginShutdown() {
        Subscriber current = subscriber.get();
        if (current == null) {
            close();
        } else {
            current.close();
        }
    }

    /**
     * Waits for this sink to close.
     *
     * @param patience the longest to wait
     * @return true if it is closed
     * @throws InterruptedException if the waiting thread is interrupted
     */
    boolean awaitClosed(Duration patience) throws InterruptedException {
        return closed.await(patience.toNanos(), TimeUnit.NANOSECONDS);
    }

    @Override
    public void send(Event event) throws IOException {
        emitter.send(SseEmitter.event().id(event.id()).data(codec.encode(event)));
    }

    @Override
    public void sendHeartbeat(Instant at) throws IOException {
        // Two comment lines in one write: the heartbeat as it always was, then the time, which stands by itself
        emitter.send(SseEmitter.event().comment("heartbeat").comment("ts " + EventCodec.timestamp(at)));
    }

    /** Releases the slot first, then completes the emitter, which can block behind a stalled write. */
    @Override
    public void close() {
        release();
        onClosed.accept(this);
        emitter.complete();
        closed.countDown();
    }

    /** The client went away: completion, timeout or a failed write. */
    void clientEnded() {
        ended = true;
        Subscriber current = subscriber.get();
        if (current != null) {
            current.close();
        }
        release();
    }

    private void release() {
        if (released.compareAndSet(false, true)) {
            releaseSlot.run();
        }
    }
}
