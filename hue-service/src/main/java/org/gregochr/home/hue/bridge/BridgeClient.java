package org.gregochr.home.hue.bridge;

import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.hue.bridge.BridgeResult.RateLimited;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.platform.core.time.Backoff;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.platform.core.time.Waiter;
import tools.jackson.databind.JsonNode;

/**
 * The only way the service talks to the Hue bridge's CLIP v2 API (PLAN 6.2). Every call goes through the one
 * {@link BridgeLimiter}, is bounded by an overall deadline, and returns a typed {@link BridgeResult}: nothing is
 * reduced to a boolean. A 429 is retried with backoff until the retry budget, counted from the call's first
 * attempt, runs out; a connection reset before any response is retried once.
 *
 * <p>Every deadline, the retry budget and the pause between retries are measured on the monotonic ticker, so a step
 * of the wall clock changes none of them. A deadline handed in must be on the ticker the client was built with.
 *
 * <p>The app key is sent on every request and is never logged, and nothing here logs a request header.
 */
public final class BridgeClient implements AutoCloseable {

    private static final String RESOURCE = "/clip/v2/resource";

    private final BridgeHttpClients clients;
    private final BridgeTransport transport;
    private final StreamOpener streamOpener;
    private final BridgeLimiter limiter;
    private final Waiter waiter;
    private final LongSupplier ticker;
    private final BridgeTimings timings;
    private final Backoff backoff;
    private final ReentrantLock pauseLock = new ReentrantLock();
    private final Condition neverSignalled = pauseLock.newCondition();

    /**
     * Creates the client for a real bridge: it builds the trust manager and the two HTTP clients itself.
     *
     * @param settings the bridge's address, ID and optional pin
     * @param appKey the application key
     * @param timings every duration and size
     * @param time the clock (for certificate dates), the ticker, the waiter and the jitter source
     * @param limiter the bridge's one limiter, shared with the event stream's reads
     */
    public BridgeClient(BridgeSettings settings, AppKey appKey, BridgeTimings timings, BridgeTime time,
            BridgeLimiter limiter) {
        this(BridgeHttpClients.create(new BridgeTrust(settings, time), timings.connect()),
            BridgeEndpoint.of(settings, appKey), timings, time, limiter);
    }

    /**
     * Creates the client on HTTP clients and an endpoint the caller built, so the endpoint may carry a port (the
     * service's tests point it at a stand-in bridge).
     *
     * @param clients the command and stream HTTP clients
     * @param endpoint where the bridge is and the key that opens it
     * @param timings every duration and size
     * @param time the clock, the ticker, the waiter and the jitter source
     * @param limiter the bridge's one limiter, which must be on the same ticker instance as {@code time}
     * @throws IllegalArgumentException if the limiter is not on the client's ticker
     */
    public BridgeClient(BridgeHttpClients clients, BridgeEndpoint endpoint, BridgeTimings timings, BridgeTime time,
            BridgeLimiter limiter) {
        this.clients = Objects.requireNonNull(clients, "clients");
        this.transport = new BridgeTransport(clients.command(), endpoint, timings.maxBodyBytes());
        this.streamOpener = new StreamOpener(clients.stream(), endpoint, timings.request());
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.waiter = time.waiter();
        this.ticker = time.ticker();
        if (!limiter.isOn(ticker)) {
            throw new IllegalArgumentException("The limiter is not on the client's ticker");
        }
        this.timings = Objects.requireNonNull(timings, "timings");
        this.backoff = new Backoff(timings.backoffInitial(), timings.backoffMax(), time.random());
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
    public BridgeResult<JsonNode> putGroupedLight(String id, JsonNode body, Deadline deadline)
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
    public BridgeResult<JsonNode> recallScene(String id, JsonNode body, Deadline deadline)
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
    public BridgeResult<JsonNode> putLight(String id, JsonNode body, Deadline deadline) throws InterruptedException {
        return put("light", id, body, CallClass.LIGHT, deadline);
    }

    /**
     * Sets one light like {@link #putLight(String, JsonNode, Deadline)}, but builds the body only once the limiter
     * has given the call its turn, at the moment it is sent: a fade that must end at a fixed moment needs the time
     * left at that moment, not when the call joined the line. A 429 retry builds the body again.
     *
     * @param id the light's Hue id
     * @param bodyAtSend builds the JSON body when the call is sent
     * @param deadline the latest moment the call may end
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> putLight(String id, Supplier<JsonNode> bodyAtSend, Deadline deadline)
            throws InterruptedException {
        String path = RESOURCE + "/light/" + BridgeRequest.safe(id);
        BridgeRequest request = new BridgeRequest("PUT", path, null, CallClass.LIGHT,
            () -> BridgeJson.mapper().writeValueAsString(bodyAtSend.get()));
        return call(request, deadline);
    }

    /**
     * Sets a group of lights like {@link #putGroupedLight(String, JsonNode, Deadline)}, but builds the body only once
     * the limiter has given the call its turn, at the moment it is sent (a ramp's call aims at the curve's value
     * then). A supplier that returns null declines the call: nothing is sent, the result is {@code Declined}, and the
     * turn it took at the limiter is given back, so a call that was never made costs no one a slot. A 429 retry asks
     * the supplier again.
     *
     * @param id the grouped light's Hue id
     * @param bodyAtSend builds the JSON body when the call is sent, or null to send nothing
     * @param deadline the latest moment the call may end
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> putGroupedLight(String id, Supplier<JsonNode> bodyAtSend, Deadline deadline)
            throws InterruptedException {
        String path = RESOURCE + "/grouped_light/" + BridgeRequest.safe(id);
        BridgeRequest request = new BridgeRequest("PUT", path, null, CallClass.GROUP, () -> {
            JsonNode body = bodyAtSend.get();
            return body == null ? null : BridgeJson.mapper().writeValueAsString(body);
        });
        return call(request, deadline);
    }

    /**
     * Reads every resource ({@code GET /clip/v2/resource}), a group call.
     *
     * @param deadline the latest moment the call may end
     * @return the typed result; a success holds the whole response, with its {@code data} array
     * @throws InterruptedException if the thread is interrupted
     */
    public BridgeResult<JsonNode> getAll(Deadline deadline) throws InterruptedException {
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
    public BridgeResult<JsonNode> getType(String type, Deadline deadline) throws InterruptedException {
        String path = RESOURCE + "/" + BridgeRequest.safe(type);
        return call(new BridgeRequest("GET", path, null, CallClass.GROUP), deadline);
    }

    /**
     * Returns the bridge's one limiter, which a ramp's pacer asks whether its line is empty.
     *
     * @return the limiter
     */
    public BridgeLimiter limiter() {
        return limiter;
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
    Deadline backgroundDeadline() {
        return Deadline.after(ticker, timings.request().multipliedBy(2));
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
            Deadline deadline) throws InterruptedException {
        String path = RESOURCE + "/" + type + "/" + BridgeRequest.safe(id);
        return call(new BridgeRequest("PUT", path, BridgeJson.mapper().writeValueAsString(body), callClass),
            deadline);
    }

    private BridgeResult<JsonNode> call(BridgeRequest request, Deadline deadline) throws InterruptedException {
        requireOnTicker(deadline);
        Deadline budgetEnd = null;
        BridgeResult<JsonNode> limited = null;
        for (int attempt = 0;; attempt++) {
            // A retry must not wait at the limiter past the rate-limit budget: the budget is what makes a call
            // that keeps hitting 429 fail as rate-limited, and not late. The limiter's deadline is exclusive and a
            // retry exactly at the end of the budget is still made, hence the nanosecond.
            boolean budgetBinds = attempt > 0 && before(budgetEnd, deadline);
            var turn = limiter.acquireTurn(request.callClass(),
                budgetBinds ? budgetEnd.plusNanos(1) : deadline);
            if (turn.isEmpty()) {
                return budgetBinds ? limited : new TimedOut<>(Stage.LIMITER, false);
            }
            long now = ticker.getAsLong();
            if (budgetEnd == null) {
                budgetEnd = Deadline.at(ticker, now + Ticker.nanos(timings.retryBudget()));
            } else if (now - budgetEnd.tick() > 0) {
                return limited;
            }
            BridgeResult<JsonNode> result = sendOnce(request, deadline, now);
            if (!(result instanceof RateLimited)) {
                if (result.wasDeclined()) {
                    turn.get().giveBack();
                }
                return result;
            }
            limited = result;
            Deadline retryAt = Deadline.after(ticker, backoff.delay(attempt));
            if (before(budgetEnd, retryAt) || !before(retryAt, deadline)) {
                return result;
            }
            pauseUntil(retryAt);
        }
    }

    /** Builds the body (which may decline the call) and sends it, within the call's deadline or its own. */
    private BridgeResult<JsonNode> sendOnce(BridgeRequest request, Deadline deadline, long now)
            throws InterruptedException {
        Deadline own = Deadline.at(ticker, now + Ticker.nanos(timings.request()));
        boolean ownDeadlineBinds = !before(deadline, own);
        return transport.send(request, ownDeadlineBinds ? own : deadline, ownDeadlineBinds);
    }

    private void requireOnTicker(Deadline deadline) {
        if (!deadline.isOn(ticker)) {
            throw new IllegalArgumentException("The deadline is not on the ticker the bridge client uses");
        }
    }

    /** Whether {@code first} falls strictly before {@code second}; both are on the client's ticker. */
    private static boolean before(Deadline first, Deadline second) {
        return first.tick() - second.tick() < 0;
    }

    private void pauseUntil(Deadline until) throws InterruptedException {
        pauseLock.lock();
        try {
            while (!until.hasPassed()) {
                waiter.awaitUntil(neverSignalled, until);
            }
        } finally {
            pauseLock.unlock();
        }
    }
}
