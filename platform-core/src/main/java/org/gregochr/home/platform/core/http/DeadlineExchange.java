package org.gregochr.home.platform.core.http;

import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * One HTTP exchange with a device, bounded by an overall deadline that covers the body too.
 *
 * <p>On Java 25, {@code HttpRequest.timeout} covers only the response headers (the fix, JDK-8208693, is in JDK 26),
 * and the JDK restarts its timer on its own internal retries. So the real bound is the wait on the future that
 * {@code sendAsync} returned, and on a timeout that same future is cancelled: cancelling a dependent stage would
 * leave the exchange running. The body is read by a subscriber that stops at the cap.
 *
 * <p>HTTP deadlines run on real time, because {@link CompletableFuture#get(long, TimeUnit)} does; the clock only
 * says how much of the deadline is left.
 *
 * <p>It makes one attempt. A caller that retries (a connection reset before any response bytes, a rate limit)
 * does so itself, around this.
 */
public final class DeadlineExchange {

    private final HttpClient client;
    private final Clock clock;
    private final long maxBodyBytes;

    /**
     * Creates an exchange.
     *
     * @param client the HTTP client to send with
     * @param clock says how much of a deadline is left
     * @param maxBodyBytes the most body bytes to collect before the exchange is {@link Exchange.TooLarge}
     * @throws NullPointerException if the client or the clock is null
     * @throws IllegalArgumentException if {@code maxBodyBytes} is zero or negative
     */
    public DeadlineExchange(HttpClient client, Clock clock, long maxBodyBytes) {
        this.client = Objects.requireNonNull(client, "client");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException("maxBodyBytes must be positive: " + maxBodyBytes);
        }
        this.maxBodyBytes = maxBodyBytes;
    }

    /**
     * Sends a request and reads the answer, once. The request's own timeout is set to the time left.
     *
     * <p>New code should use {@link #send(HttpRequest.Builder, Duration)} with
     * {@code ExecutionContext#remaining()}. The limit here is a wall-clock instant, converted to a length of time
     * once on entry, so a step of the wall clock before the call (not during it) still moves the deadline.
     *
     * @param request the request to send
     * @param limit the moment the exchange must be over; if it has passed, nothing is sent
     * @return what came of it
     * @throws InterruptedException if the thread is interrupted; the exchange is cancelled
     */
    public Exchange send(HttpRequest.Builder request, Instant limit) throws InterruptedException {
        return send(request, Duration.between(clock.instant(), limit));
    }

    /**
     * Sends a request and reads the answer, once, by a monotonic deadline. The time left is read from the deadline
     * once (one read per decision) and the exchange is bounded by that length, so a caller that retries with the
     * same deadline gives the retry only what remains.
     *
     * @param request the request to send
     * @param deadline when the exchange must be over; if it has passed, nothing is sent
     * @return what came of it
     * @throws InterruptedException if the thread is interrupted; the exchange is cancelled
     */
    public Exchange send(HttpRequest.Builder request, Deadline deadline) throws InterruptedException {
        return send(request, deadline.remaining());
    }

    /**
     * Sends a request and reads the answer, once, within a time budget. The budget is a length of time, not a
     * moment, so nothing here reads a clock: a caller that measures it on a monotonic source
     * ({@code ExecutionContext#remaining()}) is immune to a wall-clock step, which {@link #send(HttpRequest.Builder,
     * Instant)} cannot be, because its limit is a wall-clock instant converted once on entry.
     *
     * @param request the request to send
     * @param remaining how long the exchange may take; if it is zero or negative, nothing is sent
     * @return what came of it
     * @throws InterruptedException if the thread is interrupted; the exchange is cancelled
     */
    public Exchange send(HttpRequest.Builder request, Duration remaining) throws InterruptedException {
        if (remaining.isZero() || remaining.isNegative()) {
            return new Exchange.TimedOut();
        }
        AtomicBoolean responseStarted = new AtomicBoolean();
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(request.timeout(remaining).build(),
            info -> {
                responseStarted.set(true);
                return new CappedBodySubscriber(maxBodyBytes, info.statusCode());
            });
        try {
            HttpResponse<byte[]> response = future.get(remaining.toNanos(), TimeUnit.NANOSECONDS);
            return new Exchange.Answered(response.statusCode(), response.headers(), response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            return new Exchange.TimedOut();
        } catch (ExecutionException e) {
            return deadlineEndedTheConnect(e, remaining) ? new Exchange.TimedOut()
                : FailureClassifier.classify(e, responseStarted.get());
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        }
    }

    /**
     * The request's own timeout is the time left, and the JDK reports it as a connect timeout if it fires before the
     * connection is up. That is the caller's deadline passing, not an unreachable device, unless the client has a
     * connect timeout of its own that is shorter than the time left (then it was the one that fired).
     */
    private boolean deadlineEndedTheConnect(ExecutionException failure, Duration remaining) {
        return Causes.chain(failure).stream().anyMatch(HttpConnectTimeoutException.class::isInstance)
            && client.connectTimeout().map(own -> remaining.compareTo(own) <= 0).orElse(true);
    }
}
