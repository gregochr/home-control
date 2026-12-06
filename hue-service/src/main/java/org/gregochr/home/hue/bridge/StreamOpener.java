package org.gregochr.home.hue.bridge;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import tools.jackson.databind.JsonNode;

/**
 * Opens {@code GET /eventstream/clip/v2} on the stream client. The connect and the response headers must arrive
 * within the request deadline, in real time; the body then streams for as long as the connection lives, and it is
 * closed by cancelling the subscriber. Any answer but 200 is mapped as a call's answer is.
 */
final class StreamOpener {

    private static final String PATH = "/eventstream/clip/v2";
    private static final int OK = 200;

    private final HttpClient client;
    private final BridgeEndpoint endpoint;
    private final Duration deadline;
    private final ResponseReader reader = new ResponseReader(BridgeJson.mapper());

    StreamOpener(HttpClient client, BridgeEndpoint endpoint, Duration deadline) {
        this.client = client;
        this.endpoint = endpoint;
        this.deadline = deadline;
    }

    /**
     * Opens the stream.
     *
     * @param subscriber reads the body of a 200 answer
     * @return a success (with an empty body) when the stream is open and the subscriber has the body; otherwise
     *     what went wrong
     * @throws InterruptedException if the thread is interrupted; the request is cancelled
     */
    BridgeResult<JsonNode> open(HttpResponse.BodySubscriber<Void> subscriber) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(endpoint.resolve(PATH))
            .header("hue-application-key", endpoint.appKey().value())
            .header("Accept", "text/event-stream")
            .GET()
            .build();
        CompletableFuture<HttpResponse<Void>> future = client.sendAsync(request,
            info -> info.statusCode() == OK ? subscriber : HttpResponse.BodySubscribers.discarding());
        try {
            int status = future.get(deadline.toNanos(), TimeUnit.NANOSECONDS).statusCode();
            return status == OK ? new Ok<>(BridgeJson.mapper().createObjectNode()) : reader.read(status, new byte[0]);
        } catch (TimeoutException e) {
            future.cancel(true);
            return new TimedOut<>(Stage.REQUEST, true);
        } catch (ExecutionException e) {
            return FailureMapper.map(e, true);
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        }
    }
}
