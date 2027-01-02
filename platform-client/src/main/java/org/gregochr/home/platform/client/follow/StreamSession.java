package org.gregochr.home.platform.client.follow;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongConsumer;

import org.gregochr.home.platform.core.sse.SseBodySubscriber;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;

/**
 * One connection to one service's {@code GET /v1/events}, from request to close (STEP-5, "The stream loop"): it sends
 * the request, reads the answer, and for a 200 event stream follows the body until something ends it. {@link #run()}
 * blocks until then and says why.
 *
 * <p>Whoever ends the connection first (the body, the idle check, a protocol error, the loop's stop) wins
 * {@link #finish}; that cancels the body subscription, which closes the connection, and the later ones do nothing.
 * Callbacks of the body are counted while they run, so {@link #awaitQuiescent} can tell when a cancelled connection
 * has really stopped delivering.
 */
final class StreamSession {

    /** Why a connection ended. */
    enum End {
        /** The service closed the stream cleanly. */
        SERVER_CLOSED,
        /** The stream failed (a reset, a read error). */
        FAILED,
        /** Nothing was heard for the idle timeout. */
        IDLE_TIMEOUT,
        /** A payload broke the sequence. */
        PROTOCOL_ERROR,
        /** The handler gave an event up as {@link UnusableEvent}. */
        SKIPPED,
        /** The loop was stopped. */
        STOPPED,
        /** The loop was paused. */
        PAUSED,
        /** The service answered 503. */
        REFUSED,
        /** The service answered 403: the Host check refused this URL. */
        FORBIDDEN,
        /** Any other failure to open: another status, a refused or reset connection, a timeout. */
        OPEN_FAILED
    }

    /**
     * How the connection ended.
     *
     * @param end why
     * @param reason a short word or exception class name, never a body
     * @param retryAfter the {@code Retry-After} of a 503, or zero
     * @param caughtUpTick the ticker reading when the connection caught up, or null if it never did
     */
    record Result(End end, String reason, Duration retryAfter, Long caughtUpTick) {
    }

    /** What every connection of a loop shares. */
    record Parts(HttpClient client, URI uri, StreamSettings settings, StreamEnvironment environment,
            StreamOrder order, EventReader reader, Freshness freshness, Runnable progress,
            AtomicInteger openConnections, FollowedStream stream, Runnable beforeTail, Runnable onCaughtUp,
            LongConsumer onGood) {
    }

    private static final int OK = 200;
    private static final int FORBIDDEN_STATUS = 403;
    private static final int UNAVAILABLE = 503;
    private static final int RETRY_AFTER_DIGITS = 6;

    private final Parts parts;
    private final String resumeFrom;
    private final SseBodySubscriber subscriber;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition done = lock.newCondition();
    private final Condition quiet = lock.newCondition();
    private End end;
    private String reason;
    private Duration retryAfter = Duration.ZERO;
    private Long caughtUpTick;
    private ScheduledHandle idle;
    private boolean claimed;
    private int delivering;
    private boolean finishing;
    private volatile CompletableFuture<?> pending;

    StreamSession(Parts parts, long generation, String resumeFrom) {
        this.parts = parts;
        this.resumeFrom = resumeFrom;
        this.subscriber = new SseBodySubscriber(parts.settings().maxEventBytes(),
            new StreamSink(parts.stream().service(), generation, resumeFrom != null, parts.order(), parts.reader(),
                this));
    }

    /**
     * Opens the connection and follows it until it ends.
     *
     * @return how it ended
     * @throws InterruptedException if the thread is interrupted; the connection is ended as stopped
     */
    Result run() throws InterruptedException {
        if (finished()) {
            return result();
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(parts.uri())
            .header("Accept", "text/event-stream")
            .header("X-Client-Id", parts.stream().clientId())
            .timeout(parts.settings().headersTimeout())
            .GET();
        if (resumeFrom != null) {
            request.header("Last-Event-ID", resumeFrom);
        }
        CompletableFuture<HttpResponse<Void>> future = parts.client().sendAsync(request.build(), this::handle);
        pending = future;
        // A pause that came before the line above had nothing to cancel.
        if (finishedAs(End.PAUSED)) {
            future.cancel(true);
        }
        try {
            HttpResponse<Void> response = future.get(parts.settings().headersTimeout().toNanos(),
                TimeUnit.NANOSECONDS);
            return answered(response);
        } catch (TimeoutException e) {
            // The claim decides, not the clock: headers that arrived (and so claimed the session and started the
            // snapshot flowing) just as the wait ran out mean the connection is open. Only an unclaimed session fails;
            // a headers answer that comes later finds the session ended and is refused.
            if (isClaimed()) {
                return stream();
            }
            future.cancel(true);
            return failed(End.OPEN_FAILED, "timeout");
        } catch (CancellationException e) {
            // A pause or a stop has already ended the session and this changes nothing; anything else is a failure.
            return failed(End.OPEN_FAILED, "cancelled");
        } catch (ExecutionException e) {
            return failed(End.OPEN_FAILED, kind(e.getCause()));
        } catch (InterruptedException e) {
            future.cancel(true);
            finish(End.STOPPED, "stopped");
            throw e;
        }
    }

    private Result answered(HttpResponse<Void> response) throws InterruptedException {
        int status = response.statusCode();
        if (status == OK) {
            return isClaimed() ? stream() : failed(End.OPEN_FAILED, "not-event-stream");
        }
        if (status == UNAVAILABLE) {
            retryAfter = retryAfter(response.headers());
            return failed(End.REFUSED, "status-503");
        }
        if (status == FORBIDDEN_STATUS) {
            return failed(End.FORBIDDEN, "status-403");
        }
        return failed(End.OPEN_FAILED, "status-" + status);
    }

    private Result stream() throws InterruptedException {
        ScheduledHandle watch = new IdleWatch(parts.environment(), parts.freshness(), parts.settings())
            .start(() -> finish(End.IDLE_TIMEOUT, "idle"));
        lock.lock();
        try {
            idle = watch;
            if (end != null) {
                watch.cancel();
            }
            while (end == null) {
                parts.environment().waiter().awaitUntil(done,
                    Deadline.after(parts.environment().ticker(), parts.settings().progressSlice()));
            }
        } finally {
            lock.unlock();
        }
        return result();
    }

    private HttpResponse.BodySubscriber<Void> handle(HttpResponse.ResponseInfo info) {
        if (info.statusCode() == OK && isEventStream(info.headers()) && claim()) {
            return subscriber;
        }
        return new Refusal();
    }

    /**
     * A body nobody wants: it cancels the moment it is offered the stream, so an endless body is never read and the
     * connection closes at once, whatever the service sends.
     */
    static final class Refusal implements HttpResponse.BodySubscriber<Void> {

        @Override
        public CompletionStage<Void> getBody() {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            subscription.cancel();
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            // never called: the subscription is cancelled first
        }

        @Override
        public void onError(Throwable throwable) {
            // the answer is already known from its headers
        }

        @Override
        public void onComplete() {
            // nothing was read
        }
    }

    private static boolean isEventStream(HttpHeaders headers) {
        return headers.firstValue("Content-Type").map(type -> type.startsWith("text/event-stream")).orElse(false);
    }

    private boolean claim() {
        lock.lock();
        try {
            if (end != null) {
                return false;
            }
            claimed = true;
            parts.openConnections().incrementAndGet();
            parts.freshness().opened();
        } finally {
            lock.unlock();
        }
        // Outside the lock: what listens for progress may take the ordering lock.
        parts.progress().run();
        return true;
    }

    private boolean isClaimed() {
        lock.lock();
        try {
            return claimed;
        } finally {
            lock.unlock();
        }
    }

    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers.firstValue("Retry-After").orElse("").trim();
        if (value.isEmpty() || value.length() > RETRY_AFTER_DIGITS || !value.chars().allMatch(Character::isDigit)) {
            return Duration.ZERO;
        }
        return Duration.ofSeconds(Long.parseLong(value));
    }

    static String kind(Throwable failure) {
        return failure == null ? "unknown" : failure.getClass().getSimpleName();
    }

    private Result failed(End why, String what) {
        finish(why, what);
        return result();
    }

    private Result result() {
        lock.lock();
        try {
            return new Result(end, reason, retryAfter, caughtUpTick);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Ends the connection, if nothing has yet: records why, wakes the loop, cancels the body and stops the idle
     * check.
     *
     * @param why the reason
     * @param what a short word or class name
     * @return true if this call was the one that ended it
     */
    boolean finish(End why, String what) {
        ScheduledHandle watch;
        boolean release;
        lock.lock();
        try {
            if (end != null) {
                return false;
            }
            end = why;
            reason = what;
            watch = idle;
            release = claimed;
            finishing = true;
            done.signalAll();
        } finally {
            lock.unlock();
        }
        try {
            CompletableFuture<?> waiting = pending;
            if (why == End.PAUSED && !release && waiting != null) {
                waiting.cancel(true);
            }
            parts.beforeTail().run();
            subscriber.cancel();
            if (watch != null) {
                watch.cancel();
            }
            parts.freshness().closed();
            if (release) {
                parts.openConnections().decrementAndGet();
            }
        } finally {
            tailDone();
        }
        return true;
    }

    private void tailDone() {
        lock.lock();
        try {
            finishing = false;
            quiet.signalAll();
        } finally {
            lock.unlock();
        }
    }

    boolean finished() {
        lock.lock();
        try {
            return end != null;
        } finally {
            lock.unlock();
        }
    }

    private boolean finishedAs(End why) {
        lock.lock();
        try {
            return end == why;
        } finally {
            lock.unlock();
        }
    }

    /** Whether the connection opened: an event stream answered and was taken. */
    boolean opened() {
        return isClaimed();
    }

    /** Cancels the body again; the loop does this when a join times out. */
    void cancel() {
        subscriber.cancel();
    }

    /** A callback of the body begins. Returns false if the connection has already ended, so the event is dropped. */
    boolean enter() {
        lock.lock();
        try {
            delivering++;
            return end == null;
        } finally {
            lock.unlock();
        }
    }

    /** A callback of the body is over. */
    void exit() {
        lock.lock();
        try {
            delivering--;
            quiet.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Bytes arrived, whatever they turn out to be: the connection is alive, for the freshness state, the loop's
     * liveness and the idle timeout. It says nothing about recovery: that is {@link #good}.
     *
     * @return the tick they arrived at
     */
    long arrived() {
        long tick = parts.environment().ticker().getAsLong();
        parts.freshness().activity();
        parts.progress().run();
        return tick;
    }

    /**
     * What arrived at {@code arrived} was a heartbeat or an event that was taken, and its handling has returned: the
     * only signs of life that count towards a recovery. The tick is the arrival's, so a slow handling cannot make a
     * connection healthy by itself.
     */
    void good(long arrived) {
        parts.onGood().accept(arrived);
    }

    /** When the connection caught up, or null if it has not: it can still do so after it has ended. */
    Long caughtUpTick() {
        lock.lock();
        try {
            return caughtUpTick;
        } finally {
            lock.unlock();
        }
    }

    void caughtUp() {
        long now = parts.environment().ticker().getAsLong();
        lock.lock();
        try {
            if (caughtUpTick == null) {
                caughtUpTick = now;
            }
        } finally {
            lock.unlock();
        }
        parts.freshness().caughtUp();
        parts.onCaughtUp().run();
    }

    /**
     * Waits, in real time, until no callback of the body is running and the tail of {@link #finish} (which closes the
     * connection and its bookkeeping) has run, whichever thread is running it.
     *
     * @param patience how long to wait at most
     * @return true if the connection is quiet, false if a callback was still running when the time ran out
     * @throws InterruptedException if the thread is interrupted
     */
    boolean awaitQuiescent(Duration patience) throws InterruptedException {
        long nanos = patience.toNanos();
        lock.lock();
        try {
            while (delivering > 0 || finishing) {
                if (nanos <= 0) {
                    return false;
                }
                nanos = quiet.awaitNanos(nanos);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }
}
