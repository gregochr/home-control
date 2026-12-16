package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsidePath;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.testing.Fetches;
import org.gregochr.home.sonos.testing.Images;
import org.gregochr.home.sonos.testing.PlainChannel;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.Test;

/** What the fetch does around the exchange: the connect timeout it passes, what it opens and closes, and a crash. */
class OutsideFetchEdgesTest {

    private static final OutsideTarget TARGET = new OutsideTarget(OutsideHost.parse("art.example.com").orElseThrow(),
        OutsidePath.parse("/a.png").orElseThrow());
    private static final byte[] PNG = Images.png(300, 300);

    private static InetAddress pinned() {
        try {
            return InetAddress.getByAddress(new byte[] {(byte) 203, 0, 113, 7});
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A channel that records what it was asked and then fails, or throws an {@link Error}. */
    private static final class FailingChannel implements OutsideChannel {

        private final List<Duration> timeouts = new CopyOnWriteArrayList<>();
        private final AtomicInteger connects = new AtomicInteger();
        private final Error crash;

        FailingChannel(Error crash) {
            this.crash = crash;
        }

        @Override
        public Socket connect(InetAddress address, Duration timeout) throws IOException {
            connects.incrementAndGet();
            timeouts.add(timeout);
            if (crash != null) {
                throw crash;
            }
            throw new IOException("Refused");
        }

        @Override
        public Socket secure(Socket connected, OutsideHost host) {
            return connected;
        }
    }

    /** A channel to a loopback host that keeps every socket it opened. */
    private static final class KeepingChannel implements OutsideChannel {

        private final PlainChannel inner;
        private final List<Socket> opened = new CopyOnWriteArrayList<>();

        KeepingChannel(PlainChannel inner) {
            this.inner = inner;
        }

        @Override
        public Socket connect(InetAddress address, Duration timeout) throws IOException {
            Socket socket = inner.connect(address, timeout);
            opened.add(socket);
            return socket;
        }

        @Override
        public Socket secure(Socket connected, OutsideHost host) throws IOException {
            return inner.secure(connected, host);
        }
    }

    @Test
    void theConnectTimeoutIsTheConfiguredOneWhenThereIsMoreTimeThanThat() {
        ManualTicker ticker = new ManualTicker();
        FailingChannel channel = new FailingChannel(null);
        try (OutsideArtFetcher fetcher = new OutsideArtFetcher(channel, Duration.ofSeconds(1), 1_024)) {
            fetcher.fetch(TARGET, pinned(), Deadline.after(ticker, Duration.ofSeconds(30)));
        }

        assertThat(channel.timeouts).containsExactly(Duration.ofSeconds(1));
    }

    @Test
    void theConnectTimeoutIsNeverMoreThanTheTimeLeft() {
        ManualTicker ticker = new ManualTicker();
        FailingChannel channel = new FailingChannel(null);
        try (OutsideArtFetcher fetcher = new OutsideArtFetcher(channel, Duration.ofSeconds(1), 1_024)) {
            fetcher.fetch(TARGET, pinned(), Deadline.after(ticker, Duration.ofMillis(400)));
        }

        assertThat(channel.timeouts).containsExactly(Duration.ofMillis(400));
    }

    @Test
    void aDeadlineThatHasPassedOpensNothing() {
        ManualTicker ticker = new ManualTicker();
        Deadline deadline = Deadline.after(ticker, Duration.ofMillis(5));
        ticker.advance(Duration.ofMillis(5));
        FailingChannel channel = new FailingChannel(null);
        ArtResult result;
        try (OutsideArtFetcher fetcher = new OutsideArtFetcher(channel, Duration.ofSeconds(1), 1_024)) {
            result = Fetches.result(fetcher.fetch(TARGET, pinned(), deadline));
        }

        assertThat(result).isEqualTo(new ArtResult.TimedOut());
        assertThat(channel.connects).hasValue(0);
    }

    @Test
    void anErrorInsideTheExchangeIsAnErrorOfTheHostAndNotACrash() {
        FailingChannel channel = new FailingChannel(new StackOverflowError());
        try (OutsideArtFetcher fetcher = new OutsideArtFetcher(channel, Duration.ofSeconds(1), 1_024)) {
            ArtResult result = Fetches.result(fetcher.fetch(TARGET, pinned(), Deadline.after(Ticker.system(),
                TestPatience.NETWORK)));

            assertThat(result).isEqualTo(new ArtResult.SpeakerError());
        }
    }

    @Test
    void theSocketIsClosedWhenTheFetchIsOverWhateverCameOfIt() throws IOException {
        try (ScriptedHost host = new ScriptedHost(out -> {
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + PNG.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            out.write(PNG);
        })) {
            KeepingChannel channel = new KeepingChannel(PlainChannel.to(host.port()));
            try (OutsideArtFetcher fetcher = new OutsideArtFetcher(channel, Duration.ofSeconds(1), 1 << 20)) {
                ArtResult result = Fetches.result(fetcher.fetch(TARGET, pinned(), Deadline.after(Ticker.system(),
                    TestPatience.NETWORK)));

                assertThat(result).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
            }

            assertThat(channel.opened).hasSize(1).allSatisfy(socket -> assertThat(socket.isClosed()).isTrue());
        }
    }
}
