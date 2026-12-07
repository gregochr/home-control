package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Queue;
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
    public sealed interface Reply permits Answer, Reset, Stall {
    }

    /** An HTTP answer. */
    public record Answer(int status, String body) implements Reply {
    }

    /** Closes the connection without sending a byte, as a stale pooled connection does. */
    public record Reset() implements Reply {
    }

    /** Sends headers and a few body bytes, then holds the rest until the speaker is released or closed. */
    public record Stall() implements Reply {
    }

    /** A request the speaker saw, with the client port of the connection it arrived on. */
    public record Recorded(String method, String path, String soapAction, String body, int remotePort) {
    }

    private final HttpServer server;
    private final Map<String, Queue<Reply>> queued = new ConcurrentHashMap<>();
    private final Map<String, Reply> defaults = new ConcurrentHashMap<>();
    private final List<Recorded> requests = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Recorded> arrivals = new LinkedBlockingQueue<>();
    private final CountDownLatch release = new CountDownLatch(1);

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

    /** Lets every stalled body go. */
    public void release() {
        release.countDown();
    }

    @Override
    public void close() {
        release.countDown();
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String header = exchange.getRequestHeaders().getFirst("SOAPACTION");
        String path = exchange.getRequestURI().getPath();
        String key = header == null ? get(path) : header.substring(header.indexOf('#') + 1).replace("\"", "");
        Recorded recorded = new Recorded(exchange.getRequestMethod(), path, header, body,
            exchange.getRemoteAddress().getPort());
        requests.add(recorded);
        arrivals.add(recorded);
        Reply reply = next(key);
        switch (reply) {
            case Answer answer -> send(exchange, answer);
            case Reset reset -> exchange.close();
            case Stall stall -> stall(exchange);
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
            release.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        exchange.close();
    }
}
