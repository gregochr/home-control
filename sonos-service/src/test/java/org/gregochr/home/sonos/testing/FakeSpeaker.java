package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A speaker for tests: a JDK {@link HttpServer} on {@code 127.0.0.1:0}. It serves what a test programs per SOAP
 * action (or per {@code GET} path), records every request, and can reset a connection or stall a body on demand.
 * Tests wait on {@link #awaitRequest()}, never on the clock.
 */
public final class FakeSpeaker implements AutoCloseable {

    /** What the speaker does with a request. */
    public sealed interface Reply permits Answer, Reset, Stall, Held {
    }

    /** An HTTP answer, with extra response headers. */
    public record Answer(int status, String body, Map<String, String> headers) implements Reply {

        public Answer(int status, String body) {
            this(status, body, Map.of());
        }
    }

    /** Holds the request until the gate is opened (or the speaker closes), then does what {@code then} says. */
    public record Held(CountDownLatch gate, Reply then) implements Reply {
    }

    /** Closes the connection without sending a byte, as a stale pooled connection does. */
    public record Reset() implements Reply {
    }

    /** Sends headers and a few body bytes, then holds the rest until the speaker is released or closed. */
    public record Stall() implements Reply {
    }

    /** A request the speaker saw, with the client port of the connection it arrived on. */
    public record Recorded(String method, String path, String soapAction, String body, int remotePort,
                           Map<String, String> headers) {
    }

    private final HttpServer server;
    private final Map<String, Queue<Reply>> queued = new ConcurrentHashMap<>();
    private final Map<String, Reply> defaults = new ConcurrentHashMap<>();
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Recorded> arrivals = new LinkedBlockingQueue<>();
    private final CountDownLatch release = new CountDownLatch(1);
    private final Set<CountDownLatch> gates = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    private FakeSpeaker(HttpServer server) {
        this.server = server;
    }

    /** Starts a speaker on a free loopback port. */
    public static FakeSpeaker start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            FakeSpeaker speaker = new FakeSpeaker(server);
            server.createContext("/", speaker::handle);
            server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            server.start();
            return speaker;
        } catch (IOException e) {
            throw new IllegalStateException("The fake speaker could not start", e);
        }
    }

    public InetSocketAddress address() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getAddress().getPort());
    }

    /** The key to program for a GET. */
    public static String get(String path) {
        return "GET " + path;
    }

    /** Answers every request for the key, until something else is programmed. */
    public void always(String key, Reply reply) {
        defaults.put(key, reply);
    }

    /** Answers the next request for the key (after any already queued), then falls back to {@link #always}. */
    public void once(String key, Reply reply) {
        queued.computeIfAbsent(key, k -> new ConcurrentLinkedQueue<>()).add(reply);
    }

    /** What the key is answered with when nothing is queued for it. */
    public Reply reply(String key) {
        return defaults.get(key);
    }

    public void answer(String key, String body) {
        always(key, new Answer(200, body));
    }

    public void fail(String key, int status, String body) {
        always(key, new Answer(status, body));
    }

    /** Waits for the next request to arrive that has not been awaited yet. */
    public Recorded awaitRequest() throws InterruptedException {
        Recorded recorded = arrivals.poll(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        if (recorded == null) {
            throw new IllegalStateException("No request arrived");
        }
        return recorded;
    }

    public List<Recorded> requests() {
        return List.copyOf(requests);
    }

    /** The key to program for a SUBSCRIBE of an event path. */
    public static String subscribe(String path) {
        return "SUBSCRIBE " + path;
    }

    /** The key to program for an UNSUBSCRIBE of an event path. */
    public static String unsubscribe(String path) {
        return "UNSUBSCRIBE " + path;
    }

    /**
     * A gate for a {@link Held} reply; it is opened by the test, or when the speaker closes. A gate made any other
     * way is also opened when the speaker closes, once a request holds on it.
     */
    public CountDownLatch gate() {
        CountDownLatch gate = new CountDownLatch(1);
        gates.add(gate);
        return gate;
    }

    /** Lets every stalled body go. */
    public void release() {
        release.countDown();
    }

    @Override
    public void close() {
        closed = true;
        release.countDown();
        gates.forEach(CountDownLatch::countDown);
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String header = exchange.getRequestHeaders().getFirst("SOAPACTION");
        String path = exchange.getRequestURI().getPath();
        String key = header == null ? exchange.getRequestMethod() + " " + path
            : header.substring(header.indexOf('#') + 1).replace("\"", "");
        Map<String, String> headers = new java.util.HashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(java.util.Locale.ROOT),
            values.get(0)));
        Recorded recorded = new Recorded(exchange.getRequestMethod(), path, header, body,
            exchange.getRemoteAddress().getPort(), Map.copyOf(headers));
        requests.add(recorded);
        arrivals.add(recorded);
        respond(exchange, next(key));
    }

    private void respond(HttpExchange exchange, Reply reply) throws IOException {
        switch (reply) {
            case Answer answer -> send(exchange, answer);
            // thrown, not closed: the server counts a connection the handler closed itself against its limit for good
            case Reset reset -> throw new IOException("reset, as the test asked");
            case Stall stall -> stall(exchange);
            case Held held -> {
                gates.add(held.gate());
                if (closed) {
                    held.gate().countDown();
                }
                try {
                    held.gate().await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                respond(exchange, held.then());
            }
        }
    }

    private Reply next(String key) {
        Queue<Reply> queue = queued.get(key);
        Reply reply = queue == null ? null : queue.poll();
        if (reply == null) {
            reply = defaults.get(key);
        }
        return reply == null ? new Answer(404, "") : reply;
    }

    private static void send(HttpExchange exchange, Answer answer) throws IOException {
        byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/xml; charset=\"utf-8\"");
        answer.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
        exchange.sendResponseHeaders(answer.status(), bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
        exchange.close();
    }

    private void stall(HttpExchange exchange) throws IOException {
        exchange.sendResponseHeaders(200, 1_000_000);
        OutputStream out = exchange.getResponseBody();
        out.write("<partial".getBytes(StandardCharsets.UTF_8));
        out.flush();
        try {
            release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        exchange.close();
    }
}
