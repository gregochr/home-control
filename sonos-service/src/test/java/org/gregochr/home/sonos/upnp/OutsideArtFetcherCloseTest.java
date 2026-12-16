package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsidePath;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.testing.ExpiringFetch;
import org.gregochr.home.sonos.testing.Fetches;
import org.gregochr.home.sonos.testing.PlainChannel;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What the fetcher does to a connection when the deadline passes or the caller is interrupted: the host, on its side
 * of a loopback socket, sees the connection end. Each test waits for that end with the test patience.
 */
class OutsideArtFetcherCloseTest {

    private static final long CAP = 1_024;
    private static final InetAddress PINNED = InetAddress.ofLiteral("203.0.113.7");
    private static final OutsideTarget TARGET = new OutsideTarget(OutsideHost.parse("art.example.com").orElseThrow(),
        OutsidePath.parse("/images/cover.png").orElseThrow());

    private ScriptedHost host;
    private OutsideArtFetcher fetcher;

    @AfterEach
    void stop() throws IOException {
        if (fetcher != null) {
            fetcher.close();
        }
        if (host != null) {
            host.close();
        }
    }

    private ArtResult fetch(Duration within) {
        return Fetches.result(fetcher.fetch(TARGET, PINNED, Deadline.after(Ticker.system(), within)));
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

    @Test
    void aHostThatNeverAnswersIsCutAtTheDeadlineAndItsSocketIsClosed() throws Exception {
        CountDownLatch sawClose = new CountDownLatch(1);
        host = ScriptedHost.reading(client -> {
            untilClosed(client);
            sawClose.countDown();
        });
        fetcher = new OutsideArtFetcher(PlainChannel.to(host.port()), Duration.ofSeconds(1), CAP);
        ExpiringFetch running = new ExpiringFetch(fetcher, TARGET, PINNED);
        Eventually.await("the request reached the host", () -> !host.requests().isEmpty());

        running.expire();

        assertThat(running.result()).isEqualTo(new ArtResult.TimedOut());
        Eventually.await("the host saw the client close", () -> sawClose.getCount() == 0);
    }

    @Test
    void aHandshakeThatIsNeverAnsweredIsCutAtTheDeadlineAndItsSocketIsClosed() throws Exception {
        host = new ScriptedHost(out -> new CountDownLatch(1).await());
        PlainChannel channel = new PlainChannel(host.port(), true);
        fetcher = new OutsideArtFetcher(channel, Duration.ofSeconds(1), CAP);
        ExpiringFetch running = new ExpiringFetch(fetcher, TARGET, PINNED);
        Eventually.await("the handshake was reached", () -> channel.askedHost() != null);

        running.expire();

        assertThat(running.result()).isEqualTo(new ArtResult.TimedOut());
        // No request was ever sent, so the host's read of the request head ends, empty, only at the client's close.
        Eventually.await("the host saw the client close", () -> host.requests().contains(""));
    }

    @Test
    void theDeadlineClosesTheSocketTheChannelOpened() throws Exception {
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
        ExpiringFetch running = new ExpiringFetch(fetcher, TARGET, PINNED);
        Eventually.await("the exchange reached the channel", () -> inside.getCount() == 0);
        Eventually.await("the request reached the host", () -> !host.requests().isEmpty());

        running.expire();

        assertThat(running.result()).isEqualTo(new ArtResult.TimedOut());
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
}
