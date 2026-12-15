package org.gregochr.home.hue.bridge;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * One open event stream on the {@link FakeBridge}: the reply that starts it, and the handle a test uses to push
 * bytes down it, drop it, and learn that it connected and that the client closed it. Use one per connection the
 * test expects. The real bridge sends no keep-alive, so neither does this, until a test calls
 * {@link #awaitClientGone()}: from then on, while it is idle at an event boundary, it sends a comment line every
 * 20 ms of real time, which is how the fake notices that the client has gone, as a bridge that wrote to a closed
 * socket would.
 */
final class FakeStream {

    static final String PATH = "/eventstream/clip/v2";

    private static final String DROP = "\0drop";
    private static final long KEEP_ALIVE_MILLIS = 20;

    /** Well inside the server's own 5 s response limit, and far beyond what a client closing a stream takes. */
    static final Duration CLIENT_CLOSES_WITHIN = Duration.ofSeconds(4);

    private final BlockingQueue<String> chunks = new LinkedBlockingQueue<>();
    private final CountDownLatch connected = new CountDownLatch(1);
    private final CountDownLatch clientGone = new CountDownLatch(1);
    private final AtomicBoolean watching = new AtomicBoolean();

    /** The reply that opens the stream: the headers, then a {@code : hi} comment as the bridge sends. */
    FakeBridge.Reply reply() {
        return exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            OutputStream out = exchange.getResponseBody();
            write(out, ": hi\n\n");
            connected.countDown();
            boolean boundary = true;
            try {
                while (true) {
                    String chunk = chunks.poll(KEEP_ALIVE_MILLIS, TimeUnit.MILLISECONDS);
                    if (DROP.equals(chunk)) {
                        return;
                    }
                    if (chunk != null) {
                        write(out, chunk);
                        boundary = chunk.endsWith("\n\n") || chunk.endsWith("\r\n\r\n");
                    } else if (boundary && watching.get()) {
                        write(out, ": keep-alive\n\n");
                    }
                }
            } catch (IOException e) {
                clientGone.countDown();
            }
        };
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** Sends raw text, exactly as given. */
    void push(String raw) {
        chunks.add(raw);
    }

    /** Sends one event whose data is the given JSON array text. */
    void pushEvent(String json) {
        push("id: 1:0\ndata: " + json + "\n\n");
    }

    /** Ends the stream from the bridge's side. */
    void drop() {
        chunks.add(DROP);
    }

    void awaitConnected() throws InterruptedException {
        if (!connected.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("The stream was never opened");
        }
    }

    /** Blocks until a write to the client failed, which is when the client has closed its end. */
    void awaitClientGone() throws InterruptedException {
        awaitClientGone(TestPatience.NETWORK);
    }

    /**
     * As {@link #awaitClientGone()}, within a bound. The JDK HTTP server closes a response that is still going after
     * {@code sun.net.httpserver.maxRspTime} (5 s in the build), which looks like a client that left: a test that
     * means the client closed the stream itself bounds its wait below that, as {@link #CLIENT_CLOSES_WITHIN} does.
     */
    void awaitClientGone(Duration within) throws InterruptedException {
        watching.set(true);
        if (!clientGone.await(within.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new AssertionError("The client never closed the stream");
        }
    }
}
