package org.gregochr.home.hue.bridge;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;

/**
 * A stand-in for the bridge: a JDK {@code HttpsServer} on {@code 127.0.0.1} with a generated leaf certificate. It
 * records every request, counts TLS connections, and answers from a script of replies, one per request in arrival
 * order. Replies can be held on a latch, never finish, or close the connection without a word. Tests wait on its
 * latches, never on the clock.
 */
public final class FakeBridge implements AutoCloseable {

    private static final Duration PATIENCE = TestPatience.PATIENCE;

    /** What the fake saw of one request. */
    public record Recorded(String method, String path, Map<String, String> headers, String body) {
    }

    /** One scripted answer. */
    @FunctionalInterface
    public interface Reply {
        void send(HttpExchange exchange) throws Exception;
    }

    private final HttpsServer server;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentLinkedDeque<Reply> script = new ConcurrentLinkedDeque<>();
    private final Map<String, ConcurrentLinkedDeque<Reply>> pathScripts = new ConcurrentHashMap<>();
    private final Map<String, Reply> always = new ConcurrentHashMap<>();
    private final List<Recorded> requests = new ArrayList<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition arrived = lock.newCondition();
    private final AtomicInteger connections = new AtomicInteger();
    private final ConcurrentLinkedDeque<Throwable> serverFailures = new ConcurrentLinkedDeque<>();

    private FakeBridge(HttpsServer server) {
        this.server = server;
    }

    static FakeBridge start(TestPki.Issued leaf) throws Exception {
        HttpsServer https = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        FakeBridge fake = new FakeBridge(https);
        https.setHttpsConfigurator(new HttpsConfigurator(FakeTls.serverContext(leaf)) {
            @Override
            public void configure(HttpsParameters parameters) {
                fake.connections.incrementAndGet();
                super.configure(parameters);
            }
        });
        https.createContext("/", fake::handle);
        https.setExecutor(fake.executor);
        https.start();
        return fake;
    }

    public URI base() {
        return URI.create("https://127.0.0.1:" + server.getAddress().getPort());
    }

    /** Queues replies for the next requests, whatever their paths. */
    public void enqueue(Reply... replies) {
        for (Reply reply : replies) {
            script.addLast(reply);
        }
    }

    /** Queues replies for the next requests to one path; they are used before the general script. */
    public void enqueueAt(String path, Reply... replies) {
        ConcurrentLinkedDeque<Reply> queue = pathScripts.computeIfAbsent(path, key -> new ConcurrentLinkedDeque<>());
        for (Reply reply : replies) {
            queue.addLast(reply);
        }
    }

    /** Answers every request to a path that no queued reply claims. */
    public void serveAlways(String path, Reply reply) {
        always.put(path, reply);
    }

    public int connections() {
        return connections.get();
    }

    public List<Recorded> requests() {
        lock.lock();
        try {
            return List.copyOf(requests);
        } finally {
            lock.unlock();
        }
    }

    /** Forgets the requests recorded so far, for a test that warmed the client's connections first. */
    public void forgetRequests() {
        lock.lock();
        try {
            requests.clear();
        } finally {
            lock.unlock();
        }
    }

    /** The requests to one path, in arrival order. */
    public List<Recorded> requestsTo(String path) {
        return requests().stream().filter(request -> request.path().equals(path)).toList();
    }

    /** Blocks until the fake has received {@code count} requests to one path. */
    public void awaitRequestsTo(String path, int count) throws InterruptedException {
        long nanos = PATIENCE.toNanos();
        lock.lock();
        try {
            while (requests.stream().filter(request -> request.path().equals(path)).count() < count) {
                if (nanos <= 0) {
                    throw new AssertionError("Fewer than " + count + " requests arrived at " + path);
                }
                nanos = arrived.awaitNanos(nanos);
            }
        } finally {
            lock.unlock();
        }
    }

    /** Blocks until the fake has received {@code count} requests. */
    public void awaitRequests(int count) throws InterruptedException {
        long nanos = PATIENCE.toNanos();
        lock.lock();
        try {
            while (requests.size() < count) {
                if (nanos <= 0) {
                    throw new AssertionError("Only " + requests.size() + " requests arrived, wanted " + count);
                }
                nanos = arrived.awaitNanos(nanos);
            }
        } finally {
            lock.unlock();
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> headers = exchange.getRequestHeaders().entrySet().stream()
            .collect(Collectors.toMap(entry -> entry.getKey().toLowerCase(Locale.ROOT),
                entry -> String.join(",", entry.getValue())));
        record(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers, body));
        Reply reply = nextReply(exchange.getRequestURI().getPath());
        try {
            if (reply == null) {
                json(404, "{\"errors\":[{\"description\":\"nothing scripted\"}],\"data\":[]}").send(exchange);
            } else {
                reply.send(exchange);
            }
        } catch (IOException e) {
            throw e;
        } catch (AssertionError e) {
            serverFailures.add(e);
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        } finally {
            exchange.close();
        }
    }

    private Reply nextReply(String path) {
        ConcurrentLinkedDeque<Reply> queue = pathScripts.get(path);
        Reply queued = queue == null ? null : queue.pollFirst();
        if (queued != null) {
            return queued;
        }
        Reply fallback = always.get(path);
        return fallback != null ? fallback : script.pollFirst();
    }

    private void record(Recorded recorded) {
        lock.lock();
        try {
            requests.add(recorded);
            arrived.signalAll();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
        Throwable failure = serverFailures.peekFirst();
        if (failure != null) {
            throw new AssertionError("The fake bridge's server thread failed: " + failure.getMessage(), failure);
        }
    }

    // ---- replies ----

    public static Reply json(int status, String body) {
        return exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            if (bytes.length == 0) {
                exchange.sendResponseHeaders(status, -1);
            } else {
                exchange.sendResponseHeaders(status, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            }
        };
    }

    /** Closes the connection without sending a byte, as the bridge does to an idle connection. */
    public static Reply closeWithoutAnswer() {
        return HttpExchange::close;
    }

    /**
     * Sends the headers and the start of a body, then ends the connection with the body unfinished, as a bridge
     * that drops the link mid-answer does.
     */
    public static Reply cutOffMidBody() {
        return exchange -> {
            exchange.sendResponseHeaders(200, 100_000);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"data\":[".getBytes(StandardCharsets.UTF_8));
            out.flush();
        };
    }

    /** Waits for the latch, then sends the next reply. */
    public static Reply holdUntil(CountDownLatch release, Reply then) {
        return exchange -> {
            if (!release.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)) {
                throw new AssertionError("The held reply was never released");
            }
            then.send(exchange);
        };
    }

    /**
     * Sends the headers and part of a body that never finishes. It keeps writing until the client has gone, then
     * counts {@code clientGone} down, so a test can see the socket was closed.
     */
    public static Reply stall(CountDownLatch clientGone) {
        return exchange -> {
            exchange.sendResponseHeaders(200, 100_000);
            OutputStream out = exchange.getResponseBody();
            out.write("{\"data\":[".getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                while (true) {
                    // This 20 ms pause is the stalled peer dribbling its body, not the test waiting for anything.
                    new CountDownLatch(1).await(20, TimeUnit.MILLISECONDS);
                    out.write(' ');
                    out.flush();
                }
            } catch (IOException e) {
                clientGone.countDown();
            }
        };
    }
}
