package org.gregochr.home.deck.testing;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A stand-in for Companion's HTTP API on {@code 127.0.0.1:0}: it records every request (method, path, headers and
 * body) and answers each one as the test says. Held and trickling answers wait on a latch that {@link #close} also
 * releases, so a test never leaves a thread behind.
 */
public final class FakeCompanionServer implements AutoCloseable {

    /** One request as it arrived: header names in lower case, the first value of each. */
    public record Request(String method, String path, Map<String, String> headers, byte[] body) {
    }

    /** How to answer one request. */
    @FunctionalInterface
    public interface Reply {
        /** Answers on the exchange. */
        void answer(HttpExchange exchange) throws IOException;
    }

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch shutdown = new CountDownLatch(1);
    private volatile Function<Request, Reply> script = request -> status(200);

    public FakeCompanionServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        // A held answer must not block the next request, so each request gets its own virtual thread.
        server.setExecutor(executor);
        server.start();
    }

    /** Answers every request with the reply the function picks from it. */
    public void script(Function<Request, Reply> picker) {
        script = picker;
    }

    /** The server's base URL, {@code http://127.0.0.1:<port>}. */
    public URI base() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    /** Every request so far, oldest first. */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** Waits until at least {@code n} requests have arrived. */
    public void awaitRequests(int n) {
        Eventually.await(n + " requests to Companion (saw " + requests.size() + ")", () -> requests.size() >= n);
    }

    /** Answers with a status and no body. */
    public static Reply status(int code) {
        return exchange -> {
            exchange.sendResponseHeaders(code, -1);
            exchange.close();
        };
    }

    /** Answers with a status and a body of that many bytes. */
    public static Reply bodyOf(int code, int bytes) {
        return exchange -> {
            exchange.sendResponseHeaders(code, bytes);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(new byte[bytes]);
            }
        };
    }

    /** Sends the headers and one byte, then holds the connection until the server is closed: a body that trickles. */
    public Reply trickle() {
        return exchange -> {
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            out.write('x');
            out.flush();
            awaitShutdown();
            exchange.close();
        };
    }

    /** Holds the answer, with no headers sent, until the server is closed. */
    public Reply hold() {
        return exchange -> {
            awaitShutdown();
            exchange.close();
        };
    }

    /** Closes the connection without answering. */
    public static Reply hangUp() {
        return HttpExchange::close;
    }

    private void awaitShutdown() {
        try {
            shutdown.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        Map<String, String> headers = exchange.getRequestHeaders().entrySet().stream().collect(
            Collectors.toMap(entry -> entry.getKey().toLowerCase(Locale.ROOT), entry -> entry.getValue().get(0),
                (first, second) -> first));
        Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(), headers,
            exchange.getRequestBody().readAllBytes());
        requests.add(request);
        script.apply(request).answer(exchange);
    }

    @Override
    public void close() {
        shutdown.countDown();
        server.stop(0);
        executor.shutdownNow();
    }
}
