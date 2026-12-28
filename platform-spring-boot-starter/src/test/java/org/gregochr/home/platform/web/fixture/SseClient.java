package org.gregochr.home.platform.web.fixture;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A minimal event-stream client over the JDK's HTTP client: it reads on a virtual thread and hands frames to the
 * test through a queue, so a test waits on a frame and never sleeps.
 */
public final class SseClient implements AutoCloseable {

    /** One frame of the stream: an event with its id and data, or a comment such as the heartbeat. */
    public record Frame(String id, String data, String comment) {

        /**
         * Tells whether this is a comment frame.
         *
         * @return true for a comment, such as {@code heartbeat}
         */
        public boolean isComment() {
            return comment != null;
        }
    }

    private final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
    private final AtomicBoolean ended = new AtomicBoolean();
    private final AtomicReference<RuntimeException> failure = new AtomicReference<>();
    private final CompletableFuture<HttpResponse<Stream<String>>> response;
    private final Thread reader;

    private SseClient(int port, String lastEventId, String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Accept", "text/event-stream").header("X-Client-Id", "test_client");
        if (lastEventId != null) {
            builder.header("Last-Event-ID", lastEventId);
        }
        this.response = HttpClient.newHttpClient().sendAsync(builder.build(), HttpResponse.BodyHandlers.ofLines());
        this.reader = Thread.ofVirtual().unstarted(this::read);
        response.whenComplete((ignored, failure) -> {
            if (failure == null) {
                reader.start();
            } else {
                ended.set(true);
            }
        });
    }

    /**
     * Opens the event stream.
     *
     * @param port the server's port
     * @param lastEventId the {@code Last-Event-ID} to resume from, or null
     * @return the open client
     */
    public static SseClient open(int port, String lastEventId) {
        return new SseClient(port, lastEventId, "/v1/events");
    }

    /**
     * Waits for the response headers.
     *
     * @return the HTTP status
     * @throws Exception if the request failed or took too long
     */
    public int status() throws Exception {
        return response.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).statusCode();
    }

    /**
     * Waits for the next frame.
     *
     * @return the frame
     * @throws InterruptedException if the test thread is interrupted
     * @throws IllegalStateException if none came in time
     */
    public Frame next() throws InterruptedException {
        Frame frame = frames.poll(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        if (frame == null) {
            throw new IllegalStateException("No frame arrived within " + TestPatience.NETWORK);
        }
        return frame;
    }

    /**
     * Waits for the next frame that is an event, skipping comments.
     *
     * @return the event frame
     * @throws InterruptedException if the test thread is interrupted
     */
    public Frame nextEvent() throws InterruptedException {
        Frame frame = next();
        while (frame.isComment()) {
            frame = next();
        }
        return frame;
    }

    /**
     * Tells whether the server has ended the stream.
     *
     * @return true once the response body has ended
     */
    public boolean ended() {
        return ended.get();
    }

    /**
     * Returns what ended the read, if it did not end cleanly.
     *
     * @return the failure, or null
     */
    public RuntimeException failure() {
        return failure.get();
    }

    private void read() {
        try (Stream<String> lines = response.orTimeout(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).join().body()) {
            String[] pending = new String[3];
            lines.forEach(line -> collect(line, pending));
        } catch (RuntimeException e) {
            failure.set(e);
        } finally {
            ended.set(true);
        }
    }

    private void collect(String line, String[] pending) {
        if (line.isEmpty()) {
            if (pending[0] != null || pending[1] != null || pending[2] != null) {
                frames.add(new Frame(pending[0], pending[1], pending[2]));
            }
            pending[0] = null;
            pending[1] = null;
            pending[2] = null;
        } else if (line.startsWith(":")) {
            String comment = line.substring(1).trim();
            // Two comment lines of one frame: a heartbeat and its time
            pending[2] = pending[2] == null ? comment : pending[2] + "\n" + comment;
        } else if (line.startsWith("id:")) {
            pending[0] = line.substring(3).trim();
        } else if (line.startsWith("data:")) {
            pending[1] = line.substring(5).trim();
        }
    }

    @Override
    public void close() throws IOException {
        response.cancel(true);
        reader.interrupt();
    }
}
