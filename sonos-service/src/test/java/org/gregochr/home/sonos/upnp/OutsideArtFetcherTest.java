package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.Pause;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsidePath;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.testing.Images;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.PlainChannel;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The outside art client against a scripted host on loopback, with TLS kept out by a plain channel: what it sends,
 * what it pins, and above all that nothing a host does can hold it past its deadline.
 */
class OutsideArtFetcherTest {

    private static final long CAP = 1_024;
    private static final Duration SHORT = Duration.ofMillis(300);
    private static final InetAddress PINNED = address(203, 0, 113, 7);
    private static final OutsideTarget TARGET = new OutsideTarget(OutsideHost.parse("art.example.com").orElseThrow(),
        OutsidePath.parse("/images/cover.png?src=a%2Fb&w=300").orElseThrow());
    private static final byte[] PNG = Images.png(300, 300);

    private ScriptedHost host;
    private OutsideArtFetcher fetcher;

    private static InetAddress address(int... octets) {
        try {
            return InetAddress.getByAddress(new byte[] {(byte) octets[0], (byte) octets[1], (byte) octets[2],
                (byte) octets[3]});
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterEach
    void stop() throws IOException {
        if (fetcher != null) {
            fetcher.close();
        }
        if (host != null) {
            host.close();
        }
    }

    private PlainChannel serve(ScriptedHost.Script script) throws IOException {
        host = new ScriptedHost(script);
        PlainChannel channel = PlainChannel.to(host.port());
        fetcher = new OutsideArtFetcher(channel, Duration.ofSeconds(1), CAP);
        return channel;
    }

    /** Reads until the client closes its end, which is how a host can tell a fetcher let go. */
    private static void untilClosed(Socket client) {
        try {
            while (client.getInputStream().read() >= 0) {
                // Nothing more is expected from the fetcher.
            }
        } catch (IOException e) {
            // A reset is the client letting go as well.
        }
    }

    private ArtResult fetch(Duration within) {
        return fetcher.fetch(TARGET, PINNED, Deadline.after(Ticker.system(), within));
    }

    private static String okHead(int length) {
        return "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + length + "\r\n\r\n";
    }

    @Test
    void anImageIsFetchedFromThePinnedAddressForTheHost() throws IOException {
        PlainChannel channel = serve(out -> {
            out.write(okHead(PNG.length).getBytes(StandardCharsets.US_ASCII));
            out.write(PNG);
        });

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.Image(ImageType.PNG, PNG));
        assertThat(channel.askedAddress()).isEqualTo(PINNED);
        assertThat(channel.askedHost()).isEqualTo(TARGET.host());
    }

    @Test
    void theRequestIsExactlyTheseBytesAndNothingElse() throws IOException {
        serve(ScriptedHost.reply(okHead(PNG.length)));

        fetch(TestPatience.NETWORK);

        assertThat(host.requests()).containsExactly("GET /images/cover.png?src=a%2Fb&w=300 HTTP/1.1\r\n"
            + "Host: art.example.com\r\n"
            + "User-Agent: home-control\r\n"
            + "Accept: image/jpeg, image/png\r\n"
            + "Accept-Encoding: identity\r\n"
            + "Connection: close\r\n"
            + "\r\n");
        assertThat(host.connections()).isEqualTo(1);
    }

    @Test
    void aRedirectIsNotFollowed() throws IOException {
        serve(ScriptedHost.reply("HTTP/1.1 302 Found\r\nLocation: https://other.example.org/x\r\n\r\n"));

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.Refused(
            org.gregochr.home.sonos.device.ArtRefusal.REDIRECT));
        assertThat(host.connections()).isEqualTo(1);
    }

    @Test
    void anAnswerThatIsNotHttpIsNoArt() throws IOException {
        serve(ScriptedHost.reply("SSH-2.0-OpenSSH\r\n"));

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.Refused(
            org.gregochr.home.sonos.device.ArtRefusal.BAD_RESPONSE));
    }

    @Test
    void aHostThatClosesWithoutAnAnswerIsAnErrorOfTheHost() throws IOException {
        serve(out -> {
        });

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.SpeakerError());
    }

    @Test
    void aTruncatedBodyIsAnErrorNeverArt() throws IOException {
        serve(out -> {
            out.write(okHead(PNG.length + 10).getBytes(StandardCharsets.US_ASCII));
            out.write(PNG);
        });

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.SpeakerError());
    }

    @Test
    void aConnectThatFailsIsAnErrorOfTheHost() throws IOException {
        int closedPort;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }
        fetcher = new OutsideArtFetcher(PlainChannel.to(closedPort), Duration.ofSeconds(1), CAP);

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.SpeakerError());
    }

    @Test
    void aChannelThatBreaksIsAnErrorOfTheHostNotAnException() {
        OutsideChannel broken = new OutsideChannel() {
            @Override
            public Socket connect(InetAddress address, Duration timeout) {
                throw new IllegalStateException("with a message that names art.example.com");
            }

            @Override
            public Socket secure(Socket connected, OutsideHost host) {
                return connected;
            }
        };
        fetcher = new OutsideArtFetcher(broken, Duration.ofSeconds(1), CAP);

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.SpeakerError());
    }

    @Test
    void aDeadlineThatHasPassedMakesNoConnection() throws IOException {
        serve(ScriptedHost.reply(okHead(PNG.length)));

        assertThat(fetch(Duration.ZERO)).isEqualTo(new ArtResult.TimedOut());
        assertThat(host.connections()).isZero();
    }

    @Test
    void aHostThatNeverAnswersIsCutAtTheDeadlineAndItsSocketIsClosed() throws Exception {
        CountDownLatch sawClose = new CountDownLatch(1);
        host = ScriptedHost.reading(client -> {
            untilClosed(client);
            sawClose.countDown();
        });
        fetcher = new OutsideArtFetcher(PlainChannel.to(host.port()), Duration.ofSeconds(1), CAP);

        assertThat(fetch(SHORT)).isEqualTo(new ArtResult.TimedOut());
        Eventually.await("the host saw the client close", () -> sawClose.getCount() == 0);
    }

    @Test
    void aHostThatSendsOneByteAtATimeCannotHoldTheFetchPastItsDeadline() throws IOException {
        AtomicBoolean endedByClient = new AtomicBoolean();
        serve(out -> {
            out.write(okHead(PNG.length).getBytes(StandardCharsets.US_ASCII));
            try {
                for (byte next : PNG) {
                    out.write(next);
                    out.flush();
                    Pause.until(Deadline.after(Ticker.system(), Duration.ofMillis(40)));
                }
            } catch (IOException e) {
                endedByClient.set(true);
            }
        });

        assertThat(fetch(SHORT)).isEqualTo(new ArtResult.TimedOut());
        Eventually.await("the client closed its end", endedByClient::get);
    }

    @Test
    void aHostThatTricklesTheHeadersIsCutAtTheDeadline() throws IOException {
        serve(out -> {
            for (char next : "HTTP/1.1 200 OK\r\nX-Slow: yes".toCharArray()) {
                out.write(next);
                out.flush();
                Pause.until(Deadline.after(Ticker.system(), Duration.ofMillis(40)));
            }
        });

        assertThat(fetch(SHORT)).isEqualTo(new ArtResult.TimedOut());
    }

    @Test
    void aHandshakeThatIsNeverAnsweredIsCutAtTheDeadlineAndItsSocketIsClosed() throws IOException {
        host = new ScriptedHost(out -> new CountDownLatch(1).await());
        PlainChannel channel = new PlainChannel(host.port(), true);
        fetcher = new OutsideArtFetcher(channel, Duration.ofSeconds(1), CAP);

        assertThat(fetch(SHORT)).isEqualTo(new ArtResult.TimedOut());
        assertThat(channel.askedHost()).as("the handshake was reached").isNotNull();
        // No request was ever sent, so the host's read of the request head ends, empty, only at the client's close.
        Eventually.await("the host saw the client close", () -> host.requests().contains(""));
    }

    @Test
    void theDeadlineClosesTheSocketTheChannelOpened() throws IOException {
        AtomicReference<Socket> opened = new AtomicReference<>();
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch sawClose = new CountDownLatch(1);
        host = ScriptedHost.reading(client -> {
            untilClosed(client);
            sawClose.countDown();
        });
        OutsideChannel slow = new OutsideChannel() {
            @Override
            public Socket connect(InetAddress address, Duration timeout) throws IOException {
                Socket socket = new Socket(InetAddress.getLoopbackAddress(), host.port());
                opened.set(socket);
                return socket;
            }

            @Override
            public Socket secure(Socket connected, OutsideHost wanted) throws IOException {
                inside.countDown();
                return connected;
            }
        };
        fetcher = new OutsideArtFetcher(slow, Duration.ofSeconds(1), CAP);

        assertThat(fetch(SHORT)).isEqualTo(new ArtResult.TimedOut());
        assertThat(inside.getCount()).isZero();
        assertThat(opened.get().isClosed()).isTrue();
        Eventually.await("the host saw the client close", () -> sawClose.getCount() == 0);
    }

    @Test
    void anInterruptedWaitStopsTheFetchKeepsTheInterruptAndClosesTheConnection() throws Exception {
        CountDownLatch sawClose = new CountDownLatch(1);
        host = ScriptedHost.reading(client -> {
            untilClosed(client);
            sawClose.countDown();
        });
        fetcher = new OutsideArtFetcher(PlainChannel.to(host.port()), Duration.ofSeconds(1), CAP);
        AtomicReference<ArtResult> result = new AtomicReference<>();
        AtomicBoolean stillInterrupted = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            result.set(fetch(TestPatience.NETWORK));
            stillInterrupted.set(Thread.currentThread().isInterrupted());
        });
        waiter.start();
        Eventually.await("the request reached the host", () -> !host.requests().isEmpty());

        waiter.interrupt();
        waiter.join(TestPatience.NETWORK.toMillis());

        assertThat(result.get()).isEqualTo(new ArtResult.Interrupted());
        assertThat(stillInterrupted).isTrue();
        Eventually.await("the host saw the client close", () -> sawClose.getCount() == 0);
    }

    @Test
    void aFetchAfterCloseIsBusyAndOpensNothing() throws IOException {
        serve(ScriptedHost.reply(okHead(PNG.length)));
        fetcher.close();

        assertThat(fetch(TestPatience.NETWORK)).isEqualTo(new ArtResult.Busy());
        assertThat(host.connections()).isZero();
    }

    @Test
    void theConstructorRefusesWhatCannotWork() {
        PlainChannel channel = PlainChannel.to(1);

        assertThatThrownBy(() -> new OutsideArtFetcher(channel, Duration.ofSeconds(1), 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutsideArtFetcher(channel, Duration.ofSeconds(1), Integer.MAX_VALUE))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new OutsideArtFetcher(channel, Duration.ofSeconds(1), Integer.MAX_VALUE - 1)).isNotNull();
        assertThatThrownBy(() -> new OutsideArtFetcher(null, Duration.ofSeconds(1), CAP))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new OutsideArtFetcher(channel, null, CAP))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void nothingTheHostSaidOrWasCalledReachesTheLog() throws IOException {
        try (LogCapture logs = new LogCapture()) {
            serve(ScriptedHost.reply("HTTP/1.1 500 secret-token-in-reason\r\nX-Token: secret-token\r\n\r\n"));
            fetch(TestPatience.NETWORK);
            fetcher.close();
            fetcher = new OutsideArtFetcher(PlainChannel.to(1), Duration.ofMillis(100), CAP);
            fetch(TestPatience.NETWORK);

            assertThat(String.join(" ", logs.everything())).doesNotContain("secret-token", "example.com",
                "cover.png", "203.0.113.7");
        }
    }
}
