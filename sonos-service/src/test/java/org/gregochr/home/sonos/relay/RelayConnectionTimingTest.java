package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What a connection's limits of time close and what they leave alone, over a socket the test holds. */
class RelayConnectionTimingTest {

    private static final byte[] AUDIO = Frames.audio(Codec.AAC, 1, 10);
    private static final byte[] MORE = Frames.audio(Codec.AAC, 2, 10);

    /** A speaker that sends one request, takes all it is given and says nothing more until it is closed. */
    private static final class Speaker extends Socket {

        private final ByteArrayOutputStream taken = new ByteArrayOutputStream();
        private final CountDownLatch closed = new CountDownLatch(1);

        private synchronized int received() {
            return taken.size();
        }

        private synchronized String answer() {
            return taken.toString(StandardCharsets.ISO_8859_1);
        }

        private synchronized void take(int oneByte) {
            taken.write(oneByte);
        }

        @Override
        public InputStream getInputStream() {
            byte[] request = "GET /radio/a HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
            InputStream silence = new InputStream() {
                @Override
                public int read() throws IOException {
                    try {
                        assertThat(closed.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    throw new IOException("closed");
                }
            };
            return new SequenceInputStream(new ByteArrayInputStream(request), silence);
        }

        @Override
        public OutputStream getOutputStream() {
            return new OutputStream() {
                @Override
                public void write(int oneByte) {
                    take(oneByte);
                }
            };
        }

        @Override
        public InetAddress getInetAddress() {
            return InetAddress.getLoopbackAddress();
        }

        @Override
        public boolean isClosed() {
            return closed.getCount() == 0;
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }

    private final Rig rig = new Rig();
    private final Speaker speaker = new Speaker();
    private final ManualTicker server = new ManualTicker();
    private final Station station = rig.station();
    private final RelayConnection connection = new RelayConnection(speaker, id -> Optional.of(station), server);
    private Thread serving;

    @AfterEach
    void stop() throws InterruptedException {
        connection.end(EndReason.SHUTDOWN);
        // Closing the station releases a wait for audio, which this ticker never ends.
        rig.close();
        if (serving != null) {
            assertThat(serving.join(TestPatience.NETWORK)).isTrue();
        }
    }

    private void serve() {
        serving = Thread.ofVirtual().start(connection::serve);
    }

    /** Returns once the connection has started a wait for audio since the ticker last moved. */
    private void awaitAWaitFromNow() {
        long wanted = server.getAsLong();
        Eventually.await("a new wait", () -> rig.waitingUntil - wanted > 0);
    }

    private void awaitAnswer(int audio) {
        Eventually.await("the audio", () -> speaker.received() >= audio);
    }

    @Test
    void onceTheHeadIsReadItsTimeNoLongerRuns() {
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        rig.upstream.connection().gate(gate).data(AUDIO);
        serve();
        awaitAWaitFromNow();
        server.advance(Duration.ofSeconds(6));
        connection.expire();
        assertThat(speaker.isClosed()).isFalse();
        // An empty wait after six seconds is not the end of the ten allowed for the first audio.
        awaitAWaitFromNow();
        gate.release();
        awaitAnswer(AUDIO.length);
        assertThat(speaker.answer()).startsWith("HTTP/1.1 200 OK\r\n");
    }

    @Test
    void onceAWriteIsDoneItsTimeNoLongerRuns() {
        ScriptedUpstream.Gate gate = new ScriptedUpstream.Gate();
        rig.upstream.connection().data(AUDIO).gate(gate).data(MORE);
        serve();
        awaitAnswer(AUDIO.length);
        awaitAWaitFromNow();
        server.advance(Duration.ofSeconds(31));
        connection.expire();
        assertThat(speaker.isClosed()).isFalse();
        // Past the first audio's ten seconds too, and nothing is said: the stream only pauses.
        awaitAWaitFromNow();
        server.advance(Duration.ofSeconds(1));
        awaitAWaitFromNow();
        gate.release();
        awaitAnswer(AUDIO.length + MORE.length);
        assertThat(speaker.answer()).doesNotContain("503");
        assertThat(station.endings()).isEmpty();
    }

    @Test
    void aConnectionThatHasNothingOnTheClockIsNeverExpired() {
        rig.upstream.connection().data(AUDIO);
        serve();
        awaitAnswer(AUDIO.length);
        awaitAWaitFromNow();
        server.advance(Duration.ofHours(1));
        connection.expire();
        assertThat(speaker.isClosed()).isFalse();
    }

    @Test
    void aServingThreadThatIsInterruptedEndsAsAShutdownAndKeepsTheInterrupt() throws InterruptedException {
        rig.upstream.connection().data(AUDIO);
        boolean[] kept = new boolean[1];
        serving = Thread.ofVirtual().start(() -> {
            connection.serve();
            kept[0] = Thread.currentThread().isInterrupted();
        });
        awaitAnswer(AUDIO.length);
        serving.interrupt();
        assertThat(serving.join(TestPatience.NETWORK)).isTrue();
        assertThat(kept[0]).isTrue();
        assertThat(station.endings()).extracting(Ending::reason).containsExactly(EndReason.SHUTDOWN);
    }

    @Test
    void closingTheServerEndsEveryConnectionItHolds() throws IOException {
        Set<RelayConnection> open = ConcurrentHashMap.newKeySet();
        open.add(connection);
        try (RelayServer closing = new RelayServer(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                address -> true, id -> Optional.empty(), Ticker.system(), open)) {
            closing.start();
        }
        assertThat(speaker.isClosed()).isTrue();
    }
}
