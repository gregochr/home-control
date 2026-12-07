package org.gregochr.home.hue.bridge;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import tools.jackson.databind.JsonNode;

/**
 * One HTTP exchange with the bridge, bounded by an overall deadline that covers the body too.
 *
 * <p>On Java 25, {@code HttpRequest.timeout} covers only the response headers (the fix, JDK-8208693, is in JDK 26),
 * and the JDK restarts its timer on its own internal retries. So the real bound is the wait on the future that
 * {@code sendAsync} returned, and on a timeout that same future is cancelled: cancelling a dependent stage would
 * leave the exchange running. The body is read by a subscriber that stops at the cap.
 *
 * <p>HTTP deadlines run on real time, because {@link CompletableFuture#get(long, TimeUnit)} does; the clock only
 * says how much of the deadline is left.
 */
final class BridgeTransport {

    private static final String APP_KEY_HEADER = "hue-application-key";

    private final HttpClient client;
    private final BridgeEndpoint endpoint;
    private final Clock clock;
    private final long maxBodyBytes;
    private final ResponseReader reader;

    BridgeTransport(HttpClient client, BridgeEndpoint endpoint, Clock clock, long maxBodyBytes) {
        this.client = client;
        this.endpoint = endpoint;
        this.clock = clock;
        this.maxBodyBytes = maxBodyBytes;
        this.reader = new ResponseReader(BridgeJson.mapper());
    }

    /**
     * Sends a request and reads the answer. A connection reset before any response bytes is retried once, at
     * once, on a new connection: the bridge closes idle connections that the HTTP client's pool still holds. A
     * connection that fails after the response headers have arrived is not retried, because the bridge has
     * already answered and a repeated command could act twice.
     * The retry rebuilds a time-dependent body (one made by {@code bodyAt}) from the moment it is sent, so a fade
     * that was waiting for the failed attempt does not run longer than it should; a fixed body is sent unchanged.
     *
     * @param request what to send
     * @param limit the moment the call must be over
     * @param ownDeadline whether {@code limit} is the call's own request deadline (and not a command deadline)
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted; the exchange is cancelled
     */
    BridgeResult<JsonNode> send(BridgeRequest request, Instant limit, boolean ownDeadline)
            throws InterruptedException {
        BridgeResult<JsonNode> result = attempt(request, limit, ownDeadline);
        if (result instanceof Unreachable<JsonNode> unreachable && unreachable.reason() == Reason.RESET) {
            return attempt(request.sentAt(clock.instant()), limit, ownDeadline);
        }
        return result;
    }

    private BridgeResult<JsonNode> attempt(BridgeRequest request, Instant limit, boolean ownDeadline)
            throws InterruptedException {
        Duration remaining = Duration.between(clock.instant(), limit);
        if (remaining.isZero() || remaining.isNegative()) {
            return new TimedOut<>(Stage.REQUEST, ownDeadline);
        }
        AtomicBoolean headersSeen = new AtomicBoolean();
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(build(request, remaining), info -> {
            headersSeen.set(true);
            return new CappedBodySubscriber(maxBodyBytes, info.statusCode());
        });
        try {
            HttpResponse<byte[]> response = future.get(remaining.toNanos(), TimeUnit.NANOSECONDS);
            return reader.read(response.statusCode(), response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            return new TimedOut<>(Stage.REQUEST, ownDeadline);
        } catch (ExecutionException e) {
            return afterFailure(FailureMapper.map(e, ownDeadline), headersSeen.get());
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        }
    }

    private static BridgeResult<JsonNode> afterFailure(BridgeResult<JsonNode> mapped, boolean headersSeen) {
        if (headersSeen && mapped instanceof Unreachable<JsonNode> unreachable
                && unreachable.reason() == Reason.RESET) {
            return new BridgeErrors<>(0, List.of("The connection closed after the bridge began to answer"));
        }
        return mapped;
    }

    private HttpRequest build(BridgeRequest request, Duration remaining) {
        HttpRequest.BodyPublisher publisher = request.body() == null
            ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(request.body());
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint.resolve(request.path()))
            .timeout(remaining)
            .header(APP_KEY_HEADER, endpoint.appKey().value())
            .header("Accept", "application/json")
            .method(request.method(), publisher);
        if (request.body() != null) {
            builder.header("Content-Type", "application/json");
        }
        return builder.build();
    }
}
