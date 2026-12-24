package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.testing.BlockingWaiter;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** An address the relay does not know yet, over real loopback sockets: it is waited for, a while and a few at once. */
class RelayAdmissionTest {

    private static final String WARNING = "A connection to the relay was turned away: ";

    private final Rig rig = new Rig();
    private final ManualTicker ticker = new ManualTicker();
    private final List<Socket> sockets = new ArrayList<>();
    /** A permit for each address the relay has begun to wait for. */
    private final Semaphore looks = new Semaphore(0);
    /** It never polls: only a signal, or an interrupt, ends its wait. */
    private final BlockingWaiter waiter = new BlockingWaiter();
    private final KnownSpeakers speakers = new KnownSpeakers(Set::of, looks::release, waiter);
    private RelayServer server;

    @AfterEach
    void stop() throws IOException {
        for (Socket socket : sockets) {
            socket.close();
        }
        if (server != null) {
            server.close();
        }
        rig.close();
    }

    private void serve(Admission admission) throws IOException {
        server = new RelayServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), admission,
            id -> Optional.of(rig.station()), ticker);
        server.start();
    }

    private Socket request() throws IOException {
        Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port());
        socket.setSoTimeout((int) TestPatience.NETWORK.toMillis());
        sockets.add(socket);
        socket.getOutputStream().write("HEAD /radio/FV:2/7 HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        return socket;
    }

    private static void assertServed(Socket socket) throws IOException {
        InputStream in = socket.getInputStream();
        assertThat(new String(in.readNBytes(13), StandardCharsets.US_ASCII)).isEqualTo("HTTP/1.1 200 ");
    }

    private static void assertClosedUnanswered(Socket socket) throws IOException {
        int first;
        try {
            first = socket.getInputStream().read();
        } catch (SocketException reset) {
            first = -1;
        }
        assertThat(first).isEqualTo(-1);
    }

    private void awaitWait() throws InterruptedException {
        assertThat(looks.tryAcquire(TestPatience.NETWORK.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
    }

    /** Admits nobody at once; what a wait comes to is the test's. */
    private Admission waitsThen(Wait wait) {
        return new Admission() {
            @Override
            public boolean now(InetAddress address) {
                return false;
            }

            @Override
            public boolean soon(InetAddress address, Deadline deadline) throws InterruptedException {
                looks.release();
                return wait.end();
            }
        };
    }

    /** How a wait ends. */
    private interface Wait {
        boolean end() throws InterruptedException;
    }

    @Test
    void anAddressNamedWhileItWaitsIsServed() throws Exception {
        serve(speakers);
        Socket socket = request();
        awaitWait();
        waiter.awaitWaits(1);

        speakers.household(List.of(InetAddress.getLoopbackAddress()));

        assertServed(socket);
    }

    @Test
    void anAddressNotNamedWithinTwoSecondsIsTurnedAwayAndItsPlaceFreed() throws Exception {
        serve(speakers);
        Socket socket = request();
        awaitWait();
        waiter.awaitWaits(1);
        assertThat(server.room()).isEqualTo(RelayServer.CONNECTIONS_MOST - 1);
        ticker.advance(Duration.ofMillis(1_999));
        // The ticker wakes nobody, so a household with no speakers does: a moment early, it waits again.
        speakers.household(List.of());
        waiter.awaitWaits(2);
        assertThat(server.connections()).isZero();

        try (LogCapture log = new LogCapture(RelayServer.class)) {
            ticker.advance(Duration.ofMillis(1));
            speakers.household(List.of());
            assertClosedUnanswered(socket);

            assertThat(log.messages()).containsExactly(WARNING + "unknown speaker");
            assertThat(log.everything().toString()).doesNotContain("127.0.0.1");
        }
        assertThat(server.room()).isEqualTo(RelayServer.CONNECTIONS_MOST);
    }

    @Test
    void anotherSpeakerIsServedWhileOneWaits() throws Exception {
        AtomicBoolean first = new AtomicBoolean(true);
        serve(new Admission() {
            @Override
            public boolean now(InetAddress address) {
                return !first.getAndSet(false);
            }

            @Override
            public boolean soon(InetAddress address, Deadline deadline)
                    throws InterruptedException {
                looks.release();
                new CountDownLatch(1).await();
                return false;
            }
        });
        request();
        awaitWait();

        assertServed(request());
    }

    @Test
    void onlyFourWaitAtOnce() throws Exception {
        serve(speakers);
        for (int i = 0; i < RelayServer.WAITING_MOST; i++) {
            request();
            awaitWait();
        }

        try (LogCapture log = new LogCapture(RelayServer.class)) {
            assertClosedUnanswered(request());

            assertThat(log.messages()).containsExactly(WARNING + "unknown speaker");
        }
        assertThat(looks.availablePermits()).isZero();
        assertThat(server.room()).isEqualTo(RelayServer.CONNECTIONS_MOST - RelayServer.WAITING_MOST);
    }

    @Test
    void withNoRoomNothingWaits() throws Exception {
        serve(address -> true);
        for (int i = 0; i < RelayServer.CONNECTIONS_MOST; i++) {
            Socket idle = new Socket(InetAddress.getLoopbackAddress(), server.port());
            sockets.add(idle);
        }
        Eventually.await("every place taken", () -> server.room() == 0);

        try (LogCapture log = new LogCapture(RelayServer.class)) {
            assertClosedUnanswered(request());

            assertThat(log.messages()).containsExactly(WARNING + "no room");
        }
    }

    @Test
    void shutdownEndsAWaitAtOnce() throws Exception {
        serve(speakers);
        Socket socket = request();
        awaitWait();
        waiter.awaitWaits(1);

        try (LogCapture log = new LogCapture(RelayServer.class)) {
            server.close();

            assertClosedUnanswered(socket);
            assertThat(log.messages()).isEmpty();
        }
        assertThat(server.room()).isEqualTo(RelayServer.CONNECTIONS_MOST);
    }

    @Test
    void theWarningComesAtMostOnceAMinute() throws Exception {
        serve(address -> false);
        try (LogCapture log = new LogCapture(RelayServer.class)) {
            assertClosedUnanswered(request());
            assertClosedUnanswered(request());
            ticker.advance(Duration.ofSeconds(59));
            assertClosedUnanswered(request());
            assertThat(log.messages()).hasSize(1);

            ticker.advance(Duration.ofSeconds(1));
            assertClosedUnanswered(request());

            assertThat(log.messages()).containsExactly(WARNING + "unknown speaker", WARNING + "unknown speaker");
        }
    }

    @Test
    void aWaitThatTurnsAwayGivesItsWaitingPlaceBack() throws Exception {
        serve(waitsThen(() -> false));
        for (int i = 0; i <= RelayServer.WAITING_MOST; i++) {
            assertClosedUnanswered(request());

            assertThat(looks.availablePermits()).as("waits begun").isEqualTo(i + 1);
        }
    }

    @Test
    void aWaitThatAdmitsGivesItsWaitingPlaceBack() throws Exception {
        serve(waitsThen(() -> true));
        for (int i = 0; i <= RelayServer.WAITING_MOST; i++) {
            assertServed(request());
        }
        assertThat(looks.availablePermits()).as("waits begun").isEqualTo(RelayServer.WAITING_MOST + 1);
    }

    @Test
    void aFaultInTheWaitIsLoggedByClassAndFreesBothPlaces() throws Exception {
        serve(waitsThen(() -> {
            throw new IllegalStateException(Rig.ADDRESS.url());
        }));
        try (LogCapture log = new LogCapture(RelayServer.class)) {
            assertClosedUnanswered(request());

            assertThat(log.messages()).containsExactly(
                "A relay connection failed unexpectedly: IllegalStateException", WARNING + "unknown speaker");
            assertThat(log.everything().toString()).doesNotContain("sEcReT");
            assertThat(server.room()).isEqualTo(RelayServer.CONNECTIONS_MOST);
        }
        for (int i = 0; i < RelayServer.WAITING_MOST; i++) {
            assertClosedUnanswered(request());
        }
        assertThat(looks.availablePermits()).as("waits begun").isEqualTo(RelayServer.WAITING_MOST + 1);
    }

    @Test
    void anUnknownSpeakerWithNoRoomIsWarnedOfAsUnknown() throws Exception {
        AtomicBoolean known = new AtomicBoolean(true);
        serve(address -> known.get());
        for (int i = 0; i < RelayServer.CONNECTIONS_MOST; i++) {
            sockets.add(new Socket(InetAddress.getLoopbackAddress(), server.port()));
        }
        Eventually.await("every place taken", () -> server.room() == 0);
        known.set(false);

        try (LogCapture log = new LogCapture(RelayServer.class)) {
            assertClosedUnanswered(request());

            assertThat(log.messages()).containsExactly(WARNING + "unknown speaker");
        }
    }

    @Test
    void aConnectionTakenAsTheServerStopsIsNotWaitedFor() throws Exception {
        server = new RelayServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), waitsThen(() -> false),
            id -> Optional.of(rig.station()), ticker);
        server.close();
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
            client.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            sockets.add(client);

            server.admit(listener.accept());

            assertClosedUnanswered(client);
        }
        assertThat(looks.availablePermits()).as("waits begun").isZero();
    }

    @Test
    void anInterruptedWaitKeepsItsThreadInterrupted() throws Exception {
        CompletableFuture<Thread> waited = new CompletableFuture<>();
        serve(waitsThen(() -> {
            waited.complete(Thread.currentThread());
            throw new InterruptedException();
        }));

        assertClosedUnanswered(request());

        Thread thread = waited.get(TestPatience.PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(thread.join(TestPatience.PATIENCE)).isTrue();
        assertThat(thread.isInterrupted()).isTrue();
    }

    @Test
    void anAddressAdmittedAsTheServerStopsIsNotServed() throws Exception {
        serve(waitsThen(() -> {
            try {
                new CountDownLatch(1).await();
                return false;
            } catch (InterruptedException stop) {
                // Shutdown interrupts only after it has ended all it found listed: this one is admitted too late.
                return true;
            }
        }));
        Socket socket = request();
        awaitWait();

        server.close();

        assertClosedUnanswered(socket);
    }
}
