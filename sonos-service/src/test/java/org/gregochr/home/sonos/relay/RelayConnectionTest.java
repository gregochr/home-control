package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;

/** A write that makes no progress, over a socket that never takes anything. */
class RelayConnectionTest {

    /** A speaker that sends one request and then neither reads nor speaks until the socket is closed. */
    private static final class Stuck extends Socket {

        private final CountDownLatch writing = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);

        private void awaitClose() throws IOException {
            try {
                assertThat(closed.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw new IOException("closed");
        }

        @Override
        public InputStream getInputStream() {
            byte[] request = "GET /radio/a HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
            InputStream silence = new InputStream() {
                @Override
                public int read() throws IOException {
                    awaitClose();
                    return -1;
                }
            };
            return new SequenceInputStream(new ByteArrayInputStream(request), silence);
        }

        @Override
        public OutputStream getOutputStream() {
            return new OutputStream() {
                @Override
                public void write(int oneByte) throws IOException {
                    writing.countDown();
                    awaitClose();
                }
            };
        }

        @Override
        public InetAddress getInetAddress() {
            return InetAddress.getLoopbackAddress();
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }

    @Test
    void aWriteStuckForThirtySecondsIsClosed() throws InterruptedException {
        ManualTicker server = new ManualTicker();
        try (Rig rig = new Rig(); Stuck socket = new Stuck()) {
            rig.upstream.connection().data(Frames.audio(Codec.AAC, 1, 10));
            Station station = rig.station();
            RelayConnection connection = new RelayConnection(socket, id -> Optional.of(station), server);
            Thread serving = Thread.ofVirtual().start(connection::serve);
            assertThat(socket.writing.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
            server.advance(Duration.ofMillis(29_999));
            connection.expire();
            assertThat(socket.closed.getCount()).isEqualTo(1);
            server.advance(Duration.ofMillis(1));
            connection.expire();
            assertThat(serving.join(TestPatience.NETWORK)).isTrue();
            assertThat(station.endings()).extracting(Ending::reason).containsExactly(EndReason.WRITE_STUCK);
        }
    }
}
