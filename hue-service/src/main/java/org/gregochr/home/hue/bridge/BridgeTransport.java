package org.gregochr.home.hue.bridge;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.util.List;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.time.Deadline;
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
    private final ResponseReader reader;

    /** Creates the transport over a client and the bridge's endpoint. */
    BridgeTransport(HttpClient client, BridgeEndpoint endpoint, long maxBodyBytes) {
        this.exchange = new DeadlineExchange(client, maxBodyBytes);
        this.endpoint = endpoint;
        this.reader = new ResponseReader(BridgeJson.mapper());
    }

    /**
     * Sends a request and reads the answer. A connection reset before any response bytes is retried once, at
     * once, on a new connection: the bridge closes idle connections that the HTTP client's pool still holds. A
     * connection that fails after the response headers have arrived is not retried, because the bridge has
     * already answered and a repeated command could act twice.
     * The retry rebuilds a time-dependent body (one made by {@code bodyAt}) when it is sent, so a fade that was
     * waiting for the failed attempt does not run longer than it should; a fixed body is sent unchanged. The retry
     * is bound by the same deadline, so it gets only the time that is left, not a fresh allowance. If the rebuilt body
     * declines the retry, the call is not declined: the first attempt was sent, so its reset is the result and the
     * call keeps its slot at the limiter.
     *
     * @param request what to send
     * @param limit the deadline by which the call must be over
     * @param ownDeadline whether {@code limit} is the call's own request deadline (and not a command deadline)
     * @return the typed result
     * @throws InterruptedException if the thread is interrupted; the exchange is cancelled
     */
    BridgeResult<JsonNode> send(BridgeRequest request, Deadline limit, boolean ownDeadline)
            throws InterruptedException {
        BridgeRequest first = request.atSend();
        if (first.declined()) {
            return new BridgeResult.Declined<>();
        }
        BridgeResult<JsonNode> result = attempt(first, limit, ownDeadline);
        if (result instanceof Unreachable<JsonNode> unreachable && unreachable.reason() == Reason.RESET) {
            BridgeRequest again = request.atSend();
            return again.declined() ? result : attempt(again, limit, ownDeadline);
        }
        return result;
    }

    private BridgeResult<JsonNode> attempt(BridgeRequest request, Deadline limit, boolean ownDeadline)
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
