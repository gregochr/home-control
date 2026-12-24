package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.relay.Frames.Codec;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The relay port, over real loopback sockets. */
class RelayServerTest {

    private static final byte[] AUDIO = Frames.audio(Codec.AAC, 1, 100);

    private final Rig rig = new Rig();
    private final Station station = rig.station();
    private final ManualTicker manual = new ManualTicker();
    private final List<Socket> sockets = new ArrayList<>();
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

    private void serve(Predicate<InetAddress> allowed, LongSupplier ticker) throws IOException {
        server = new RelayServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), allowed::test,
            id -> "FV:2/7".equals(id) ? Optional.of(station) : Optional.empty(), ticker);
        server.start();
    }

    private void serve() throws IOException {
        serve(address -> true, Ticker.system());
    }

    private Socket connect() throws IOException {
        Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port());
        socket.setSoTimeout((int) TestPatience.NETWORK.toMillis());
        sockets.add(socket);
        return socket;
    }

    private Socket request(String head) throws IOException {
        Socket socket = connect();
        socket.getOutputStream().write((head + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        return socket;
    }

    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        while (!bytes.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n")) {
            int next = in.read();
            if (next < 0) {
                break;
            }
            bytes.write(next);
        }
        return bytes.toString(StandardCharsets.US_ASCII);
    }

    private static void assertClosedUnanswered(Socket socket) throws IOException {
        int first;
        try {
            first = socket.getInputStream().read();
        } catch (java.net.SocketException reset) {
            first = -1;
        }
        assertThat(first).isEqualTo(-1);
    }

    private void awaitEnding(EndReason reason) {
        Eventually.await("an ending: " + reason,
            () -> station.endings().stream().anyMatch(ending -> ending.reason() == reason));
    }

    @Test
    void aGetPlaysTheStationWithNoLengthUntilTheStationStops() throws IOException {
        ScriptedUpstream.Connection upstream = rig.upstream.connection().type("audio/aacp").data(AUDIO);
        serve();
        Socket socket = request("GET /radio/FV:2/7?x=1 HTTP/1.1\r\nHost: relay");
        InputStream in = socket.getInputStream();
        assertThat(head(in)).isEqualTo("HTTP/1.1 200 OK\r\nContent-Type: audio/aacp\r\n"
            + "Cache-Control: no-store\r\nConnection: close\r\n\r\n");
        upstream.awaitParked();
        assertThat(in.readNBytes(AUDIO.length)).isEqualTo(AUDIO);
        station.close();
        assertThat(in.read()).isEqualTo(-1);
        awaitEnding(EndReason.STATION_ENDED);
    }

    @Test
    void aListenerThatAsksForTitlesGetsThemAtTheRelaysInterval() throws IOException {
        byte[] long1 = Frames.audio(Codec.AAC, 2, 75);
        rig.upstream.connection().metadata(1_000).data(Frames.icy(long1, 1_000, "A - B"));
        serve();
        InputStream in = request("GET /radio/FV:2/7 HTTP/1.1\r\nIcy-MetaData: 1").getInputStream();
        assertThat(head(in)).contains("icy-metaint: 8000\r\n");
        assertThat(in.readNBytes(8_000)).isEqualTo(Frames.slice(long1, 0, 8_000));
        byte[] block = Frames.block("StreamTitle='A - B';");
        assertThat(in.readNBytes(block.length)).isEqualTo(block);
        assertThat(in.readNBytes(1_000)).isEqualTo(Frames.slice(long1, 8_000, 9_000));
    }

    @Test
    void aHeadAnswersWithoutOpeningTheStation() throws IOException {
        serve();
        InputStream in = request("HEAD /radio/FV:2/7 HTTP/1.1").getInputStream();
        assertThat(head(in)).startsWith("HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\n");
        assertThat(in.read()).isEqualTo(-1);
        assertThat(rig.upstream.opens()).isZero();
        assertThat(station.endings()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "GET /radio/other HTTP/1.1, 404 Not Found",
        "GET /radio/ HTTP/1.1, 404 Not Found",
        "GET /FV:2/7 HTTP/1.1, 404 Not Found",
        "GET /xadio/FV:2/7 HTTP/1.1, 404 Not Found",
        "POST /radio/FV:2/7 HTTP/1.1, 405 Method Not Allowed"})
    void everythingElseIsRefused(String line, String status) throws IOException {
        serve();
        InputStream in = request(line).getInputStream();
        assertThat(head(in)).startsWith("HTTP/1.1 " + status + "\r\n");
        assertThat(rig.upstream.opens()).isZero();
    }

    @Test
    void aStationThatCannotBeJoinedIs503() throws IOException {
        station.close();
        serve();
        InputStream in = request("GET /radio/FV:2/7 HTTP/1.1").getInputStream();
        assertThat(head(in)).startsWith("HTTP/1.1 503 ");
    }

    @Test
    void anAddressThatIsNotAllowedGetsNothing() throws IOException {
        serve(address -> false, Ticker.system());
        assertClosedUnanswered(request("GET /radio/FV:2/7 HTTP/1.1"));
        assertThat(server.connections()).isZero();
        assertThat(rig.upstream.opens()).isZero();
    }

    @Test
    void anAddressWhoseCheckFailsIsRefusedToo() throws IOException {
        serve(address -> {
            throw new IllegalStateException("no topology");
        }, Ticker.system());
        assertClosedUnanswered(request("GET /radio/FV:2/7 HTTP/1.1"));
        assertThat(server.connections()).isZero();
        assertThat(rig.upstream.opens()).isZero();
    }

    @ParameterizedTest
    @CsvSource({"GET /radio/FV:2/7 SPDY/3", "nonsense", "GET /radio/FV:2/7"})
    void aRequestThatIsNotHttpIsClosed(String line) throws IOException {
        serve();
        try (LogCapture log = new LogCapture(RelayServer.class)) {
            assertClosedUnanswered(request(line));
            Eventually.await("the connection to go", () -> server.connections() == 0);
            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void aHeadOfMoreThanEightKilobytesIsClosed() throws IOException {
        serve();
        assertClosedUnanswered(request("GET /radio/FV:2/7 HTTP/1.1\r\nX: " + "a".repeat(RequestHead.MOST)));
        assertThat(rig.upstream.opens()).isZero();
    }

    @Test
    void aRequestHeadMustArriveWithinFiveSeconds() throws IOException {
        serve(address -> true, manual);
        Socket socket = connect();
        socket.getOutputStream().write('G');
        Eventually.await("the connection", () -> server.connections() == 1);
        manual.advance(Duration.ofMillis(4_999));
        server.sweep();
        assertThat(server.connections()).isEqualTo(1);
        manual.advance(Duration.ofMillis(1));
        // The server's own sweep closes it.
        assertClosedUnanswered(socket);
    }

    @Test
    void atMostThirtyTwoConnectionsAtOnce() throws IOException {
        serve(address -> true, manual);
        for (int at = 0; at < RelayServer.CONNECTIONS_MOST; at++) {
            connect();
        }
        Eventually.await("32 connections", () -> server.connections() == 32);
        assertClosedUnanswered(connect());
        sockets.getFirst().close();
        Eventually.await("room again", () -> server.connections() == 31);
        connect();
        Eventually.await("the 32nd", () -> server.connections() == 32);
    }

    @Test
    void aListenerGoingAwayIsNoticedThoughNothingIsBeingSent() throws IOException {
        rig.upstream.connection().data(AUDIO);
        serve();
        Socket socket = request("GET /radio/FV:2/7 HTTP/1.1");
        head(socket.getInputStream());
        socket.getInputStream().readNBytes(AUDIO.length);
        socket.close();
        awaitEnding(EndReason.CLIENT_CLOSED);
        Eventually.await("the connection to go", () -> server.connections() == 0);
        assertThat(station.endings()).extracting(Ending::reason).containsExactly(EndReason.CLIENT_CLOSED);
    }

    @Test
    void withNoAudioForTenSecondsItIs503() throws IOException {
        serve(address -> true, manual);
        InputStream in = request("GET /radio/FV:2/7 HTTP/1.1").getInputStream();
        Eventually.await("the listener", () -> station.connectedSince(InetAddress.getLoopbackAddress(), 0));
        manual.advance(Duration.ofSeconds(10));
        assertThat(head(in)).startsWith("HTTP/1.1 503 ");
        awaitEnding(EndReason.NO_AUDIO);
    }

    @Test
    void theTenSecondsAreKeptThoughTheyRunOutJustAsAWaitIsDated() throws IOException {
        long start = manual.getAsLong();
        // The time runs out on the connection's own thread, after it has joined and as it dates its next wait: from
        // then on the clock stands still, so a wait dated past the ten seconds would never end.
        serve(address -> true, () -> {
            if ("relay-listener".equals(Thread.currentThread().getName()) && station.listening()
                    && manual.getAsLong() == start) {
                manual.advance(Duration.ofSeconds(10));
            }
            return manual.getAsLong();
        });

        InputStream in = request("GET /radio/FV:2/7 HTTP/1.1").getInputStream();

        assertThat(head(in)).startsWith("HTTP/1.1 503 ");
        awaitEnding(EndReason.NO_AUDIO);
    }

    @Test
    void closingEndsEveryConnectionAndFreesThePort() throws IOException {
        ScriptedUpstream.Connection upstream = rig.upstream.connection().data(AUDIO);
        serve();
        Socket listening = request("GET /radio/FV:2/7 HTTP/1.1");
        head(listening.getInputStream());
        Socket silent = connect();
        upstream.awaitParked();
        Eventually.await("both", () -> server.connections() == 2);
        int port = server.port();
        server.close();
        assertThat(listening.getInputStream().readAllBytes()).hasSizeLessThanOrEqualTo(AUDIO.length);
        assertClosedUnanswered(silent);
        awaitEnding(EndReason.SHUTDOWN);
        InetAddress loopback = InetAddress.getLoopbackAddress();
        assertThatThrownBy(() -> new Socket(loopback, port)).isInstanceOf(IOException.class);
    }

    @Test
    void aPortThatIsTakenFailsTheStart() throws IOException {
        serve();
        RelayServer second = new RelayServer(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), server.port()), address -> true,
            id -> Optional.empty(), Ticker.system());
        assertThatThrownBy(second::start).isInstanceOf(IOException.class);
        second.close();
    }

    @Test
    void aFailingAcceptIsNotTriedAgainAtOnce() throws IOException {
        serve();
        AtomicInteger accepts = new AtomicInteger();
        try (ServerSocket failing = new ServerSocket() {
            @Override
            public Socket accept() throws IOException {
                accepts.incrementAndGet();
                throw new IOException("no descriptors");
            }

            @Override
            public boolean isClosed() {
                return accepts.get() >= 2;
            }
        }) {
            long began = Ticker.system().getAsLong();
            server.accept(failing);
            assertThat(Thread.currentThread().isInterrupted()).isFalse();
            assertThat(accepts).hasValue(2);
            assertThat(Duration.ofNanos(Ticker.system().getAsLong() - began)).isGreaterThan(Duration.ofMillis(900));
        }
    }

    @Test
    void anInterruptWhileAcceptsFailIsKept() throws IOException {
        serve();
        AtomicInteger accepts = new AtomicInteger();
        try (ServerSocket failing = new ServerSocket() {
            @Override
            public Socket accept() throws IOException {
                accepts.incrementAndGet();
                throw new IOException("no descriptors");
            }

            @Override
            public boolean isClosed() {
                return accepts.get() >= 2;
            }
        }) {
            Thread.currentThread().interrupt();
            server.accept(failing);
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    @Test
    void aSocketThatCannotBeBoundIsClosed() throws IOException {
        serve();
        RelayServer second = new RelayServer(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), server.port()), address -> true,
            id -> Optional.empty(), Ticker.system());
        try (ServerSocket socket = new ServerSocket()) {
            assertThatThrownBy(() -> second.bind(socket)).isInstanceOf(IOException.class);
            assertThat(socket.isClosed()).isTrue();
        }
    }

    @Test
    void closingStopsEveryThreadAtOnce() throws IOException {
        // On a ticker that stands still, a listener's thread waits until it is interrupted.
        serve(address -> true, manual);
        request("GET /radio/FV:2/7 HTTP/1.1");
        Eventually.await("the listener", () -> station.connectedSince(InetAddress.getLoopbackAddress(), 0));
        try (LogCapture log = new LogCapture(RelayServer.class)) {
            server.close();
            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void anInterruptedCloseKeepsTheInterrupt() throws IOException {
        serve();
        Thread.currentThread().interrupt();
        server.close();
        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void aConnectionAcceptedAsTheServerStopsIsEnded() throws IOException {
        serve();
        server.close();
        try (ServerSocket other = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket client = new Socket(other.getInetAddress(), other.getLocalPort())) {
            client.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            server.admit(other.accept());
            assertClosedUnanswered(client);
        }
    }

    @Test
    void closingDoesNotWaitForEverForAConnectionThatWillNotStop() throws IOException {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch looking = new CountDownLatch(1);
        server = new RelayServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), address -> true, id -> {
            looking.countDown();
            while (release.getCount() > 0) {
                Thread.onSpinWait();
            }
            return Optional.empty();
        }, Ticker.system());
        server.start();
        request("GET /radio/x HTTP/1.1");
        Eventually.await("the lookup", () -> looking.getCount() == 0);
        try (LogCapture log = new LogCapture(RelayServer.class)) {
            server.close();
            assertThat(log.messages()).containsExactly("A relay connection's thread did not stop in time");
        } finally {
            release.countDown();
        }
    }

    @Test
    void closingClosesThePortEvenWhileTheAcceptThreadIsBusy() throws IOException {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch asked = new CountDownLatch(1);
        // Held on the accept thread itself, where an interrupt closes nothing: only close() can free the port.
        serve(address -> {
            asked.countDown();
            while (release.getCount() > 0) {
                Thread.onSpinWait();
            }
            return false;
        }, Ticker.system());
        int port = server.port();
        connect();
        Eventually.await("the accept thread", () -> asked.getCount() == 0);
        try (Socket client = new Socket()) {
            server.close();
            InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
            assertThatThrownBy(() -> client.connect(address)).isInstanceOf(IOException.class);
        } finally {
            release.countDown();
        }
    }

    @Test
    void theRequestHeadIsReadByItsRules() throws IOException {
        // A stray CR before the end of a line, and a bare LF in a header, are not the end of the head.
        assertThat(parse("GET /a HTTP/1.1\r\r\n\r\n")).contains(new RequestHead("GET", "/a", false));
        assertThat(parse("GET /a HTTP/1.1\r\nX: a\n\r\nIcy-MetaData: 1\r\n\r\n"))
            .contains(new RequestHead("GET", "/a", true));
        assertThat(parse("GET /a HTTP/1.1\r\nX: a\0b\r\n\r\n")).contains(new RequestHead("GET", "/a", false));
        assertThat(parse("GET /a HTTP/1.1\r\nUpgrade: 1\r\n\r\n")).contains(new RequestHead("GET", "/a", false));
        assertThat(parse("GET /a HTTP/1.1\r\nIcy-MetaData: 1\r\nX: y\r\n\r\n"))
            .contains(new RequestHead("GET", "/a", true));
        String start = "GET /a HTTP/1.1\r\nX: ";
        String most = start + "a".repeat(RequestHead.MOST - start.length() - 4) + "\r\n\r\n";
        assertThat(parse(most)).isPresent();
        assertThat(parse(most.replace("X: ", "X: a"))).isEmpty();
        assertThat(parse("\r\n\r\n")).isEmpty();
        assertThat(parse("GET /a?b HTTP/1.1\r\nX: a\rb\r\nnocolon\r\nIcy-MetaData: 0\r\n\r\n"))
            .contains(new RequestHead("GET", "/a", false));
        assertThat(parse("GET /a HTTP/1.0\r\nicy-metadata:1\r\n\r\n")).contains(new RequestHead("GET", "/a", true));
        assertThat(parse("GET /a HTTP/1.0\r\n")).isEmpty();
    }

    private static Optional<RequestHead> parse(String text) throws IOException {
        return RequestHead.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void closingWhatFailsToCloseIsQuiet() {
        AtomicInteger closes = new AtomicInteger();
        Quietly.close(() -> {
            closes.incrementAndGet();
            throw new IOException("gone");
        });
        assertThat(closes).hasValue(1);
    }
}
