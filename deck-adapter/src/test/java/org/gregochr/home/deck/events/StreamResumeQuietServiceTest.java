package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.state.SubscriberSink;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/**
 * The adapter's follower against a service whose stream is quiet: the service's real state store and subscribers,
 * served as the services serve them, where the response headers go out with the first thing written (Spring's
 * {@code SseEmitter} does the same). The store's clock never moves, so no periodic heartbeat is ever queued: a
 * resume with nothing missed gets only what opening the stream itself writes.
 */
class StreamResumeQuietServiceTest {

    @Test
    void aResumeWithNothingMissedOpensAndCatchesUp() throws Exception {
        try (QuietService service = new QuietService();
                StreamRig rig = new StreamRig(ServiceName.HUE, StreamRig.hueSettings(),
                    ignored -> service.uri())) {
            rig.loop.start();
            StreamRig.until("the first connection to catch up", () -> rig.link() == LinkState.OK);

            service.drop(0);
            StreamRig.until("the drop to be seen", () -> rig.link() == LinkState.OFFLINE);
            rig.reconnect(StreamRig.SECOND);

            StreamRig.until("the resumed connection to catch up", () -> rig.link() == LinkState.OK);
            assertThat(service.resumedFrom).containsExactly(service.epoch() + "-1");
            assertThat(service.written.get(1)).as("nothing was missed, so nothing was replayed")
                .containsExactly(": heartbeat");
            assertThat(rig.loop.openConnections()).isEqualTo(1);
        }
    }

    @Test
    void aDropWaitsForAWriteUnderWay() throws Exception {
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (QuietService service = new QuietService();
                StreamRig rig = new StreamRig(ServiceName.HUE, StreamRig.hueSettings(),
                    ignored -> service.uri())) {
            AtomicBoolean ranOut = new AtomicBoolean();
            service.beforeHeartbeat = () -> {
                writing.countDown();
                try {
                    // A fake server's hold is bounded: a test that never lets it go fails, and nothing hangs.
                    ranOut.set(!release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            };
            // Released however the test ends, before the service is closed: its close waits for the writer.
            try {
                rig.loop.start();
                assertThat(writing.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

                Thread dropping = Thread.ofPlatform().start(() -> service.drop(0));
                // An exchange's stream is not safe to close while it is written: the end of the stream can be lost.
                StreamRig.until("the drop to wait or to have returned", () ->
                    dropping.getState() == Thread.State.WAITING || !dropping.isAlive());
                assertThat(dropping.isAlive()).as("the drop waits for the write").isTrue();

                release.countDown();
                dropping.join(TimeUnit.SECONDS.toMillis(TestPatience.NETWORK_SECONDS));
                StreamRig.until("the drop to be seen", () -> rig.link() == LinkState.OFFLINE);
                assertThat(ranOut).as("the hold was let go by the test, not by running out").isFalse();
            } finally {
                release.countDown();
            }
        }
    }

    /** {@code GET /v1/events} on {@code 127.0.0.1:0} over a real state store with one resource. */
    private static final class QuietService implements AutoCloseable {

        final List<String> resumedFrom = new CopyOnWriteArrayList<>();
        final List<List<String>> written = new CopyOnWriteArrayList<>();

        private final ManualScheduler scheduler = new ManualScheduler();
        private final ResourceKey hue = ResourceKey.of("hue");
        private final StateStore store = new StateStore(hue, scheduler.clock(), scheduler);
        private final EventCodec codec = EventCodec.withDefaultMapper();
        private final List<Connection> connections = new CopyOnWriteArrayList<>();
        private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        private final HttpServer server;
        private volatile Runnable beforeHeartbeat = () -> { };

        QuietService() throws IOException {
            store.update(new ResourceId(hue, ResourceKind.of("bridge"), ResourceKey.of("home")),
                state -> new ResourceState(Map.of("online", true), null, null, null));
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.setExecutor(executor);
            server.createContext("/v1/events", this::follow);
            server.start();
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/events");
        }

        String epoch() {
            return store.epoch();
        }

        /** Ends the stream of the given connection, as a service or a network does. */
        void drop(int number) {
            connections.get(number).close();
        }

        private void follow(HttpExchange exchange) {
            String lastEventId = exchange.getRequestHeaders().getFirst("Last-Event-ID");
            if (lastEventId != null) {
                resumedFrom.add(lastEventId);
            }
            Connection connection = new Connection(exchange, new CopyOnWriteArrayList<>());
            written.add(connection.lines);
            connections.add(connection);
            connection.subscriber = store.subscribe(lastEventId, connection);
        }

        @Override
        public void close() {
            connections.forEach(Connection::close);
            server.stop(0);
            executor.shutdownNow();
        }

        private final class Connection implements SubscriberSink {

            private final HttpExchange exchange;
            private final List<String> lines;
            private OutputStream body;
            private volatile Subscriber subscriber;
            /**
             * One thread at a time writes or closes the exchange: its stream is not safe otherwise, and a heartbeat
             * written during the close can go out in place of the chunk that ends the stream.
             */
            private final Lock exchanging = new ReentrantLock();
            private boolean ended;

            private Connection(HttpExchange exchange, List<String> lines) {
                this.exchange = exchange;
                this.lines = lines;
            }

            @Override
            public void send(Event event) throws IOException {
                write("id: " + event.id() + "\ndata: " + codec.encode(event));
            }

            @Override
            public void sendHeartbeat(Instant at) throws IOException {
                write(": heartbeat");
            }

            private void write(String frame) throws IOException {
                exchanging.lock();
                try {
                    if (ended) {
                        throw new IOException("The stream was closed");
                    }
                    if (body == null) {
                        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                        exchange.sendResponseHeaders(200, 0);
                        body = exchange.getResponseBody();
                    }
                    lines.add(frame);
                    if (frame.startsWith(":")) {
                        beforeHeartbeat.run();
                    }
                    body.write((frame + "\n\n").getBytes(StandardCharsets.UTF_8));
                    body.flush();
                } finally {
                    exchanging.unlock();
                }
            }

            @Override
            public void close() {
                Subscriber current = subscriber;
                if (current != null) {
                    current.close();
                }
                exchanging.lock();
                try {
                    ended = true;
                    exchange.close();
                } finally {
                    exchanging.unlock();
                }
            }
        }
    }
}
