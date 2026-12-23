package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Upstream;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.ScriptedHost;
import org.junit.jupiter.api.Test;

/** The relay client's deadlines, read timeouts and closing. */
class StreamingUpstreamTimeTest extends StationClientHarness {

    @Test
    void aSilentStationTimesTheReadOut() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        closing.add(done::countDown);
        ScriptedHost server = host(out -> {
            out.write(HEAD.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            done.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        });
        try (Upstream.Stream stream = open(client(server), "http://station.example.com/?t=" + SECRET)) {
            Throwable thrown = catchThrowable(() -> stream.read(new byte[10], Duration.ofMillis(20)));
            assertThat(thrown).isInstanceOf(SocketTimeoutException.class);
            assertNothingSecret(thrown);
        }
    }

    @Test
    void closingFromAnotherThreadEndsABlockedRead() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        closing.add(done::countDown);
        ScriptedHost server = host(out -> {
            out.write(HEAD.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            done.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        });
        Upstream.Stream stream = open(client(server), "http://station.example.com/");
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread reader = Thread.ofVirtual().start(
            () -> ended.set(catchThrowable(() -> stream.read(new byte[10], TestPatience.SOCKET))));
        // Only once the reader is inside the socket read.
        Eventually.await("the read", () -> Arrays.stream(reader.getStackTrace())
            .anyMatch(frame -> frame.getClassName().endsWith("NioSocketImpl")));
        stream.close();
        assertThat(reader.join(TestPatience.NETWORK)).isTrue();
        assertThat(ended.get()).isInstanceOf(IOException.class).isNotInstanceOf(SocketTimeoutException.class);
    }

    private void assertOpenEndsAtTheDeadline(StreamingUpstream client, String url) throws Exception {
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread opener = Thread.ofVirtual().start(() -> ended.set(catchThrowable(() -> client.open(
            new StationAddress(url), Deadline.after(Ticker.system(), Duration.ofSeconds(1))))));
        assertThat(opener.join(TestPatience.NETWORK)).isTrue();
        assertThat(ended.get()).isInstanceOf(IOException.class);
    }

    private static void trickle(OutputStream out, AtomicInteger sent) throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        // Each byte comes well within any socket timeout, for longer than the test waits.
        for (int at = 0; at < 1_000; at++) {
            out.write('H');
            out.flush();
            sent.incrementAndGet();
            never.await(100, TimeUnit.MILLISECONDS);
        }
    }

    @Test
    void aHeadThatTricklesIsEndedAtTheDeadline() throws Exception {
        assertOpenEndsAtTheDeadline(client(host(out -> trickle(out, new AtomicInteger()))),
            "http://station.example.com/");
    }

    @Test
    void aHandshakeThatNeverEndsIsEndedAtTheDeadline() throws Exception {
        // Not a ScriptedHost: it waits for a request head, which a handshake never sends.
        ServerSocket raw = closed(new ServerSocket(0, 1, InetAddress.getLoopbackAddress()));
        AtomicInteger sent = new AtomicInteger();
        Thread.ofVirtual().start(() -> {
            try (Socket accepted = raw.accept()) {
                // A TLS record that says it is long, then comes a byte at a time: no socket time-out ever passes.
                accepted.getOutputStream().write(new byte[] {0x16, 0x03, 0x03, 0x40, 0x00});
                trickle(accepted.getOutputStream(), sent);
            } catch (Exception e) {
                // The client has gone.
            }
        });
        assertOpenEndsAtTheDeadline(client(SSLContext.getDefault(), port -> raw.getLocalPort()),
            "https://station.example.com/");
        // It was the trickle that was cut short, not a handshake that failed at once.
        assertThat(sent.get()).isGreaterThanOrEqualTo(5);
    }

    @Test
    void aDeadlineAlreadyPassedOpensNothing() throws Exception {
        StreamingUpstream client = client(SSLContext.getDefault(), port -> port);
        StationAddress address = new StationAddress("http://station.example.com/");
        Deadline passed = Deadline.after(Ticker.system(), Duration.ZERO);
        assertThatThrownBy(() -> client.open(address, passed)).isInstanceOf(IOException.class);
        assertThat(ports).isEmpty();
    }

    @Test
    void aDeadlineUsedUpByTheLookupConnectsNowhere() {
        ManualTicker ticker = new ManualTicker();
        OutsideLookups slow = new OutsideLookups(name -> {
            ticker.advance(Duration.ofSeconds(30));
            return new InetAddress[] {Ip.v4(93, 184, 216, 34)};
        }, new LocalAddresses(List::of));
        try (StreamingUpstream client = new StreamingUpstream(slow, port -> new Unreachable())) {
            StationAddress address = new StationAddress("http://station.example.com/");
            Deadline deadline = Deadline.after(ticker, TestPatience.SOCKET);
            assertThatThrownBy(() -> client.open(address, deadline)).isInstanceOf(IOException.class);
        }
    }

    /** A channel that must not be asked for a connection. */
    private static final class Unreachable implements OutsideChannel {

        @Override
        public Socket connect(InetAddress address, Duration timeout) {
            throw new AssertionError("connected after the deadline");
        }

        @Override
        public Socket secure(Socket connected, OutsideHost host) {
            throw new AssertionError("secured a connection that was never made");
        }
    }
}
