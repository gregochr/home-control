package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Upstream;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What the relay's client does to its sockets and lookups. */
class StreamingUpstreamSocketsTest extends StationClientHarness {

    private static final String ADDRESS = "http://station.example.com/a";

    private final List<Recorded> sockets = new CopyOnWriteArrayList<>();

    /** A socket that remembers its read timeouts and its closing. */
    private static final class Recorded extends Socket {

        private final List<Integer> timeouts = new CopyOnWriteArrayList<>();
        private final CountDownLatch closing = new CountDownLatch(1);

        @Override
        public synchronized void setSoTimeout(int timeout) throws SocketException {
            timeouts.add(timeout);
            super.setSoTimeout(timeout);
        }

        @Override
        public synchronized void close() throws IOException {
            closing.countDown();
            super.close();
        }
    }

    private StreamingUpstream recording(ScriptedHost server) {
        return closed(new StreamingUpstream(lookups(), port -> new OutsideChannel() {
            @Override
            public Socket connect(InetAddress address, Duration timeout) throws IOException {
                Recorded socket = new Recorded();
                sockets.add(socket);
                socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.port()),
                    (int) timeout.toMillis());
                return socket;
            }

            @Override
            public Socket secure(Socket connected, OutsideHost name) throws IOException {
                throw new IOException("plain only");
            }
        }));
    }

    private ScriptedHost redirecting(String location, String then) throws IOException {
        AtomicReference<String> answer = new AtomicReference<>(
            "HTTP/1.1 302 Found\r\nLocation: " + location + "\r\n\r\n");
        return host(out -> out.write(answer.getAndSet(then).getBytes(StandardCharsets.US_ASCII)));
    }

    private List<Boolean> closedSockets() {
        return sockets.stream().map(Socket::isClosed).toList();
    }

    @Test
    void theRedirectingAnswerIsClosedAndTheOneFollowedToIsLeftOpen() throws Exception {
        try (Upstream.Stream stream = open(recording(redirecting("/b", HEAD)), ADDRESS)) {
            assertThat(stream.status()).isEqualTo(200);
            assertThat(closedSockets()).containsExactly(true, false);
        }
        assertThat(closedSockets()).containsExactly(true, true);
    }

    @Test
    void aSecondRedirectLeavesNothingOpen() throws Exception {
        String again = "HTTP/1.1 302 Found\r\nLocation: /c\r\n\r\n";
        assertRetryable(recording(redirecting("/b", again)), ADDRESS);
        assertThat(closedSockets()).containsExactly(true, true);
    }

    @Test
    void aRedirectThatCannotBeFollowedLeavesNothingOpen() throws Exception {
        assertRetryable(recording(redirecting("http://inside.example.com/", HEAD)), ADDRESS);
        assertThat(closedSockets()).containsExactly(true);
    }

    @Test
    void aBadHeadClosesTheSocket() throws Exception {
        assertRetryable(recording(host(ScriptedHost.reply("nonsense\r\n\r\n"))), ADDRESS);
        assertThat(closedSockets()).containsExactly(true);
    }

    @Test
    void theHeadIsReadUnderASocketTimeoutOfWhatIsLeft() throws Exception {
        StreamingUpstream client = recording(host(ScriptedHost.reply(HEAD)));
        Deadline deadline = Deadline.after(new ManualTicker(), Duration.ofSeconds(7));
        try (Upstream.Stream stream = client.open(new StationAddress(ADDRESS), deadline)) {
            assertThat(stream.status()).isEqualTo(200);
            assertThat(sockets.getFirst().timeouts).containsExactly(7_000);
        }
    }

    @Test
    void anOpenedStreamIsNotClosedWhenTheOpeningDeadlinePasses() throws Exception {
        StreamingUpstream client = recording(host(ScriptedHost.reply(HEAD)));
        Deadline deadline = Deadline.after(Ticker.system(), Duration.ofSeconds(2));
        try (Upstream.Stream stream = client.open(new StationAddress(ADDRESS), deadline)) {
            assertThat(stream.status()).isEqualTo(200);
            // Waits well past the deadline for a close that must never come.
            assertThat(sockets.getFirst().closing.await(3, TimeUnit.SECONDS)).isFalse();
        }
    }

    @Test
    void aClosedClientLooksNothingUpAndConnectsNowhere() throws Exception {
        StreamingUpstream client = recording(host(ScriptedHost.reply(HEAD)));
        client.close();
        assertRetryable(client, ADDRESS);
        assertThat(sockets).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 503})
    void closingAStreamClosesBothItsSockets(int status) throws Exception {
        Socket plain = new Socket();
        Socket talking = new Socket();
        new StationStream(plain, talking, InputStream.nullInputStream(), new StationHead(status, Map.of())).close();
        assertThat(plain.isClosed()).isTrue();
        assertThat(talking.isClosed()).isTrue();
    }
}
