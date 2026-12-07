package org.gregochr.home.hue.bridge;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import tools.jackson.databind.JsonNode;

/**
 * The only way the service talks to the Hue bridge's CLIP v2 API (PLAN 6.2). Every call goes through the one
 * {@link BridgeLimiter}, is bounded by an overall deadline, and returns a typed {@link BridgeResult}: nothing is
 * reduced to a boolean. A 429 is retried with backoff until the retry budget, counted from the call's first
 * attempt, runs out; a connection reset before any response is retried once.
 *
 * <p>The app key is sent on every request and is never logged, and nothing here logs a request header.
 */
public final class BridgeClient implements AutoCloseable {

    private static final String RESOURCE = "/clip/v2/resource";
    private static final Pattern SAFE_SEGMENT = Pattern.compile("[A-Za-z0-9_-]+");

    private final BridgeHttpClients clients;
    private final BridgeTransport transport;
    private final StreamOpener streamOpener;
    private final BridgeLimiter limiter;
    private final Waiter waiter;
    private final Clock clock;
    private final BridgeTimings timings;
    private final RateLimitBackoff backoff;
    private final ReentrantLock pauseLock = new ReentrantLock();
    private final Condition neverSignalled = pauseLock.newCondition();

    /**
     * Creates the client for a real bridge: it builds the trust manager and the two HTTP clients itself.
     *
     * @param settings the bridge's address, ID and optional pin
     * @param appKey the application key
     * @param timings every duration and size
     * @param clock the clock
     * @param random the jitter source for 429 backoff
     * @param limiter the bridge's one limiter, shared with the event stream's reads
     * @param waiter how the client waits between 429 retries
     */
    public BridgeClient(BridgeSettings settings, AppKey appKey, BridgeTimings timings, Clock clock,
            RandomGenerator random, BridgeLimiter limiter, Waiter waiter) {
        this(BridgeHttpClients.create(new BridgeTrust(settings, clock), timings.connect()),
            BridgeEndpoint.of(settings, appKey), timings, clock, random, limiter, waiter);
    }

    /**
     * Creates the client on HTTP clients and an endpoint the caller built, so the endpoint may carry a port (the
     * service's tests point it at a stand-in bridge).
     *
     * @param clients the command and stream HTTP clients
     * @param endpoint where the bridge is and the key that opens it
     * @param timings every duration and size
     * @param clock the clock
     * @param random the jitter source for 429 backoff
     * @param limiter the bridge's one limiter
     * @param waiter how the client waits between 429 retries
     */
    public BridgeClient(BridgeHttpClients clients, BridgeEndpoint endpoint, BridgeTimings timings, Clock clock,
            RandomGenerator random, BridgeLimiter limiter, Waiter waiter) {
        this.clients = Objects.requireNonNull(clients, "clients");
        this.transport = new BridgeTransport(clients.command(), endpoint, clock, timings.maxBodyBytes());
        this.streamOpener = new StreamOpener(clients.stream(), endpoint, timings.request());
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.waiter = Objects.requireNonNull(waiter, "waiter");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.timings = Objects.requireNonNull(timings, "timings");
        this.backoff = new RateLimitBackoff(timings.backoffInitial(), timings.backoffMax(), random);
    }

    /**
     * Sets a group of lights ({@code PUT /clip/v2/resource/grouped_light/{id}}), a group call.
     *
     * @param id the grouped light's Hue id
     * @param body the JSON body
     * @param deadline the latest moment the call may end, such as a command's execution deadline
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> putGroupedLight(String id, JsonNode body, Instant deadline)
            throws InterruptedException {
        return put("grouped_light", id, body, CallClass.GROUP, deadline);
    }

    /**
     * Recalls a scene ({@code PUT /clip/v2/resource/scene/{id}}), a group call.
     *
     * @param id the scene's Hue id
     * @param body the JSON body
     * @param deadline the latest moment the call may end
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> recallScene(String id, JsonNode body, Instant deadline)
            throws InterruptedException {
        return put("scene", id, body, CallClass.GROUP, deadline);
    }

    /**
     * Sets one light ({@code PUT /clip/v2/resource/light/{id}}), a light call.
     *
     * @param id the light's Hue id
     * @param body the JSON body
     * @param deadline the latest moment the call may end
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> putLight(String id, JsonNode body, Instant deadline) throws InterruptedException {
        return put("light", id, body, CallClass.LIGHT, deadline);
    }

    /**
     * Sets one light like {@link #putLight(String, JsonNode, Instant)}, but builds the body only once the limiter
     * has given the call its turn, from the time it is sent: a fade that must end at a fixed moment needs the time
     * left at that moment, not when the call joined the line. A 429 retry builds the body again.
     *
     * @param id the light's Hue id
     * @param bodyAt builds the JSON body from the time the call is sent
     * @param deadline the latest moment the call may end
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> putLight(String id, Function<Instant, JsonNode> bodyAt, Instant deadline)
            throws InterruptedException {
        BridgeRequest request = new BridgeRequest("PUT", RESOURCE + "/light/" + safe(id), null, CallClass.LIGHT);
        return call(request, sentAt -> BridgeJson.mapper().writeValueAsString(bodyAt.apply(sentAt)), deadline);
    }

    /**
     * Reads every resource ({@code GET /clip/v2/resource}), a group call.
     *
     * @param deadline the latest moment the call may end
     * @return the typed result; a success holds the whole response, with its {@code data} array
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> getAll(Instant deadline) throws InterruptedException {
        return call(new BridgeRequest("GET", RESOURCE, null, CallClass.GROUP), deadline);
    }

    /**
     * Reads one resource type ({@code GET /clip/v2/resource/{type}}), a group call.
     *
     * @param type the type, such as {@code grouped_light}
     * @param deadline the latest moment the call may end
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> getType(String type, Instant deadline) throws InterruptedException {
        return call(new BridgeRequest("GET", RESOURCE + "/" + safe(type), null, CallClass.GROUP), deadline);
    }

    /**
     * Returns the opener of the event stream ({@code GET /eventstream/clip/v2}), which uses the stream client and
     * not the limiter.
     *
     * @return the opener
     */
    StreamOpener streamOpener() {
        return streamOpener;
    }

    /**
     * Returns the deadline for a background read (the resync, the probe, reconciliation): twice the request
     * deadline from now, so the call may wait up to one request time at the limiter and still has its own full
     * request time for the bridge.
     *
     * @return the deadline
     */
    Instant backgroundDeadline() {
        return clock.instant().plus(timings.request().multipliedBy(2));
    }

    /**
     * Returns the cap on one response, which the event stream also uses as the cap on one event.
     *
     * @return the most bytes a response may have
     */
    long maxEventBytes() {
        return timings.maxBodyBytes();
    }

    /** Stops both HTTP clients and cancels what they are doing. */
    @Override
    public void close() {
        clients.close();
    }

    private BridgeResult<JsonNode> put(String type, String id, JsonNode body, CallClass callClass,
            Instant deadline) throws InterruptedException {
        String path = RESOURCE + "/" + type + "/" + safe(id);
        return call(new BridgeRequest("PUT", path, BridgeJson.mapper().writeValueAsString(body), callClass),
            deadline);
    }

    private BridgeResult<JsonNode> call(BridgeRequest request, Instant deadline) throws InterruptedException {
        return call(request, null, deadline);
    }

    private BridgeResult<JsonNode> call(BridgeRequest request, Function<Instant, String> bodyAt, Instant deadline)
            throws InterruptedException {
        Instant budgetEnd = null;
        BridgeResult<JsonNode> limited = null;
        for (int attempt = 0;; attempt++) {
            // A retry must not wait at the limiter past the rate-limit budget: the budget is what makes a call
            // that keeps hitting 429 fail as rate-limited, and not late. The limiter's deadline is exclusive and a
            // retry exactly at the end of the budget is still made, hence the nanosecond.
            boolean budgetBinds = attempt > 0 && budgetEnd.isBefore(deadline);
            if (!limiter.acquire(request.callClass(), budgetBinds ? budgetEnd.plusNanos(1) : deadline)) {
                return budgetBinds ? limited : new TimedOut<>(Stage.LIMITER, false);
            }
            Instant now = clock.instant();
            if (budgetEnd == null) {
                budgetEnd = now.plus(timings.retryBudget());
            } else if (now.isAfter(budgetEnd)) {
                return limited;
            }
            Instant own = now.plus(timings.request());
            boolean ownDeadlineBinds = !own.isAfter(deadline);
            BridgeRequest toSend = bodyAt == null ? request : request.withBody(bodyAt.apply(now));
            BridgeResult<JsonNode> result = transport.send(toSend, ownDeadlineBinds ? own : deadline,
                ownDeadlineBinds);
            if (!(result instanceof RateLimited)) {
                return result;
            }
            limited = result;
            Instant retryAt = clock.instant().plus(backoff.delay(attempt));
            if (retryAt.isAfter(budgetEnd) || !retryAt.isBefore(deadline)) {
                return result;
            }
            pauseUntil(retryAt);
        }
    }

    private void pauseUntil(Instant until) throws InterruptedException {
        pauseLock.lock();
        try {
            while (clock.instant().isBefore(until)) {
                waiter.awaitUntil(neverSignalled, until);
            }
        } finally {
            pauseLock.unlock();
        }
    }

    private static String safe(String segment) {
        if (!SAFE_SEGMENT.matcher(segment).matches()) {
            throw new IllegalArgumentException("Not a Hue resource id or type: " + segment);
        }
        return segment;
    }
}
