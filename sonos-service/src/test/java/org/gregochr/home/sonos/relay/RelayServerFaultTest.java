package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What a fault of ours in one connection does to the server, and the order a connection gives up its place in. */
class RelayServerFaultTest {

    private static final InetSocketAddress LOOPBACK = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);

    private final Rig rig = new Rig();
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

    private void serve(RelayServer created) throws IOException {
        server = created;
        server.start();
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

    private static void assertClosedUnanswered(Socket socket) throws IOException {
        int first;
        try {
            first = socket.getInputStream().read();
        } catch (SocketException reset) {
            first = -1;
        }
        assertThat(first).isEqualTo(-1);
    }

    @Test
    void aFaultInWhoMayConnectClosesThatConnectionOnly() throws IOException {
        AtomicInteger asked = new AtomicInteger();
        serve(new RelayServer(LOOPBACK, address -> {
            if (asked.getAndIncrement() == 0) {
                throw new IllegalStateException(Rig.ADDRESS.url());
            }
            return true;
        }, id -> Optional.of(rig.station()), Ticker.system()));
        try (LogCapture log = new LogCapture(RelayServer.class)) {
            assertClosedUnanswered(connect());
            InputStream in = request("HEAD /radio/FV:2/7 HTTP/1.1").getInputStream();
            assertThat(new String(in.readNBytes(13), StandardCharsets.US_ASCII)).isEqualTo("HTTP/1.1 200 ");
            assertThat(log.messages()).containsExactly(
                "A relay connection failed unexpectedly: IllegalStateException",
                "A connection to the relay was turned away: unknown speaker");
            assertThat(log.everything().toString()).doesNotContain("sEcReT");
        }
    }

    @Test
    void aFaultInTheStationLookupClosesTheConnectionAndFreesItsPlace() throws IOException {
        serve(new RelayServer(LOOPBACK, address -> true, id -> {
            throw new IllegalStateException(Rig.ADDRESS.url());
        }, Ticker.system()));
        try (LogCapture log = new LogCapture(RelayServer.class)) {
            assertClosedUnanswered(request("GET /radio/x HTTP/1.1"));
            Eventually.await("the place back",
                () -> server.connections() == 0 && server.room() == RelayServer.CONNECTIONS_MOST);
            assertThat(log.messages())
                .containsExactly("A relay connection failed unexpectedly: IllegalStateException");
            assertThat(log.everything().toString()).doesNotContain("sEcReT");
        }
    }

    @Test
    void aPlaceIsFreeBeforeTheConnectionIsSeenToBeGone() throws IOException {
        List<Integer> roomAtRemoval = new CopyOnWriteArrayList<>();
        Set<RelayConnection> open = new CopyOnWriteArraySet<>() {
            @Override
            public boolean remove(Object connection) {
                roomAtRemoval.add(server.room());
                return super.remove(connection);
            }
        };
        serve(new RelayServer(LOOPBACK, address -> true, id -> Optional.empty(), Ticker.system(), open));
        request("GET /radio/x HTTP/1.1");
        Eventually.await("the removal", () -> !roomAtRemoval.isEmpty());
        assertThat(roomAtRemoval).containsExactly(RelayServer.CONNECTIONS_MOST);
    }
}
