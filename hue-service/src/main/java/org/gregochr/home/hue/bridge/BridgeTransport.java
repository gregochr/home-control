package org.gregochr.home.hue.bridge;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import tools.jackson.databind.JsonNode;

/**
 * Hue's side of one HTTP exchange with the bridge: it builds the request, hands it to the shared
 * {@link DeadlineExchange} (which bounds the whole exchange, body included, and makes one attempt), and turns the
 * outcome into a {@link BridgeResult}. The one retry, after a connection reset, is here.
 */
final class BridgeTransport {

    private static final String APP_KEY_HEADER = "hue-application-key";

    private final DeadlineExchange exchange;
    private final BridgeEndpoint endpoint;
    private final Clock clock;
    private final ResponseReader reader;

    BridgeTransport(HttpClient client, BridgeEndpoint endpoint, Clock clock, long maxBodyBytes) {
        this.exchange = new DeadlineExchange(client, clock, maxBodyBytes);
        this.endpoint = endpoint;
        this.clock = clock;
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
        return switch (exchange.send(build(request), limit)) {
            case Exchange.Answered answered -> reader.read(answered.status(), answered.body());
            case Exchange.Failed failed -> afterFailure(FailureMapper.map(failed, ownDeadline),
                failed.responseStarted());
            case Exchange.Unsuccessful other -> FailureMapper.map(other, ownDeadline);
        };
    }

    static BridgeResult<JsonNode> afterFailure(BridgeResult<JsonNode> mapped, boolean headersSeen) {
        if (headersSeen && mapped instanceof Unreachable<JsonNode> unreachable
                && unreachable.reason() == Reason.RESET) {
            return new BridgeErrors<>(0, List.of("The connection closed after the bridge began to answer"));
        }
        return mapped;
    }

    private HttpRequest.Builder build(BridgeRequest request) {
        HttpRequest.BodyPublisher publisher = request.body() == null
            ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(request.body());
        HttpRequest.Builder builder = HttpRequest.newBuilder(endpoint.resolve(request.path()))
            .header(APP_KEY_HEADER, endpoint.appKey().value())
            .header("Accept", "application/json")
            .method(request.method(), publisher);
        if (request.body() != null) {
            builder.header("Content-Type", "application/json");
        }
        return builder;
    }
}
