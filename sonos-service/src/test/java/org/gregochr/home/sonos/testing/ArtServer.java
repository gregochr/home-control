package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A speaker's art server on 127.0.0.1 and a port the system picks. It answers what a test scripted for a path, can
 * hold a request until the test lets it go, and records every request it received, so a test can prove that nothing
 * reached it.
 */
public final class ArtServer implements AutoCloseable {

    /** What to answer. */
    public record Answer(int status, String contentType, byte[] body, Map<String, String> headers) {

        public static Answer ok(String contentType, byte[] body) {
            return new Answer(200, contentType, body, Map.of());
        }

        public static Answer status(int status) {
            return new Answer(status, null, new byte[0], Map.of());
        }

        public static Answer redirect(int status, String location) {
            return new Answer(status, null, new byte[0], Map.of("Location", location));
        }
    }

    private final HttpServer server;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final CountDownLatch released = new CountDownLatch(1);
    private final Set<String> stalled = ConcurrentHashMap.newKeySet();
    private final CountDownLatch bodyStarted = new CountDownLatch(1);
    private volatile boolean holding;
    private volatile CountDownLatch arrived = new CountDownLatch(1);

    public ArtServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String target = exchange.getRequestURI().getRawPath()
                + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery());
            requests.add(target);
            arrived.countDown();
            if (holding) {
                awaitReleased();
            }
            Answer answer = answers.getOrDefault(target, Answer.status(404));
            answer.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            if (answer.contentType() != null) {
                exchange.getResponseHeaders().add("Content-Type", answer.contentType());
            }
            exchange.sendResponseHeaders(answer.status(), answer.body().length == 0 ? -1 : answer.body().length);
            if (answer.body().length > 0) {
                try (OutputStream out = exchange.getResponseBody()) {
                    if (stalled.contains(target)) {
                        // A body that trickles: the first byte, then nothing until the test lets go.
                        out.write(answer.body(), 0, 1);
                        out.flush();
                        bodyStarted.countDown();
                        awaitReleased();
                    }
                    out.write(answer.body(), stalled.contains(target) ? 1 : 0,
                        answer.body().length - (stalled.contains(target) ? 1 : 0));
                } catch (IOException e) {
                    // The client gave up (a body over its cap): nothing more to send.
                }
            }
            exchange.close();
        });
        server.start();
    }

    private void awaitReleased() {
        try {
            released.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Makes the body of this path's answer trickle: its first byte, then nothing until {@link #release()}. */
    public void stallBody(String pathAndQuery) {
        stalled.add(pathAndQuery);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    /** Scripts the answer for a path and query. */
    public void answer(String pathAndQuery, Answer answer) {
        answers.put(pathAndQuery, answer);
    }

    /** Makes every request wait until {@link #release()}. */
    public void hold() {
        holding = true;
    }

    /** Lets every held request, and later ones, answer. */
    public void release() {
        released.countDown();
    }

    /** Whether a stalled body has sent its first byte, which is after the headers. */
    public boolean bodyStarted() {
        return bodyStarted.getCount() == 0;
    }

    /** Waits until a request has arrived. */
    public void awaitRequest() throws InterruptedException {
        if (!arrived.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("No request reached the art server");
        }
    }

    /** The paths and queries asked for, in order. */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        released.countDown();
        server.stop(0);
    }
}
