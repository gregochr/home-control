package org.gregochr.home.admin.testing;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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
 * A stand-in for one of the device services on {@code 127.0.0.1:0}: it records every request (method, path and
 * headers) and answers each one as the test says, with a scripted body and status, a held answer, a trickling body or
 * too many bytes. Held answers wait on a latch that {@link #close} also releases, so a test never leaves a thread
 * behind, and a test waits for "n requests arrived" instead of sleeping.
 */
public final class FakeService implements AutoCloseable {

    /** One request as it arrived: header names in lower case, the first value of each. */
    public record Request(String method, String path, String query, Map<String, String> headers) {
    }

    /** How to answer one request. */
    @FunctionalInterface
    public interface Reply {
        /**
         * Answers on the exchange.
         *
         * @param exchange the exchange
         * @throws IOException if the answer cannot be written
         */
        void answer(HttpExchange exchange) throws IOException;
    }

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch shutdown = new CountDownLatch(1);
    private volatile Function<Request, Reply> script = request -> status(200);

    /**
     * Starts the server.
     *
     * @throws IOException if the loopback port cannot be bound
     */
    public FakeService() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        // A held answer must not block the next request, so each request gets its own virtual thread.
        server.setExecutor(executor);
        server.start();
    }

    /**
     * Answers every request with the reply the function picks from it.
     *
     * @param picker chooses the reply
     */
    public void script(Function<Request, Reply> picker) {
        script = picker;
    }

    /**
     * Gives the server's base URL.
     *
     * @return {@code http://127.0.0.1:<port>}
     */
    public URI base() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    /**
     * Gives every request so far.
     *
     * @return the requests, oldest first
     */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /**
     * Waits until at least {@code n} requests have arrived.
     *
     * @param n how many
     */
    public void awaitRequests(int n) {
        Eventually.await(n + " requests to the fake service (saw " + requests.size() + ")",
            () -> requests.size() >= n);
    }

    /**
     * Answers with a status and no body.
     *
     * @param code the status
     * @return the reply
     */
    public static Reply status(int code) {
        return exchange -> {
            exchange.sendResponseHeaders(code, -1);
            exchange.close();
        };
    }

    /**
     * Answers with a status and a JSON body.
     *
     * @param code the status
     * @param body the body text
     * @return the reply
     */
    public static Reply json(int code, String body) {
        return exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        };
    }

    /**
     * Answers with a status, some headers and a body of bytes.
     *
     * @param code the status
     * @param headers the response headers to send
     * @param body the body
     * @return the reply
     */
    public static Reply bytes(int code, Map<String, String> headers, byte[] body) {
        return exchange -> {
            headers.forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            exchange.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        };
    }

    /**
     * Answers with a status and a body of that many bytes.
     *
     * @param code the status
     * @param bytes how many bytes
     * @return the reply
     */
    public static Reply bodyOf(int code, int bytes) {
        return exchange -> {
            exchange.sendResponseHeaders(code, bytes);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(new byte[bytes]);
            }
        };
    }

    /**
     * Sends the headers and one byte, then holds the connection until the server is closed: a body that trickles.
     *
     * @return the reply
     */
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

    /**
     * Holds the answer, with no headers sent, until the server is closed.
     *
     * @return the reply
     */
    public Reply hold() {
        return exchange -> {
            awaitShutdown();
            exchange.close();
        };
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
        String query = exchange.getRequestURI().getRawQuery();
        Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
            query == null ? "" : query, headers);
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
