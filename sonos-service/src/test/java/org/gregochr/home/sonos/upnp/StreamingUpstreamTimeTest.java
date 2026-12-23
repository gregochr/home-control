package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;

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
        stream.close();
        assertThat(reader.join(TestPatience.NETWORK)).isTrue();
        assertThat(ended.get()).isInstanceOf(IOException.class).isNotInstanceOf(SocketTimeoutException.class);
    }

    private void assertOpenEndsAtTheDeadline(ScriptedHost.Script script, String url) throws Exception {
        StreamingUpstream client = client(host(script));
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread opener = Thread.ofVirtual().start(() -> ended.set(catchThrowable(() -> client.open(
            new StationAddress(url), Deadline.after(Ticker.system(), Duration.ofSeconds(1))))));
        assertThat(opener.join(TestPatience.NETWORK)).isTrue();
        assertThat(ended.get()).isInstanceOf(IOException.class);
    }

    private static void trickle(OutputStream out) throws Exception {
        CountDownLatch never = new CountDownLatch(1);
        // Each byte comes well within any socket timeout, for longer than the test waits.
        for (int at = 0; at < 1_000; at++) {
            out.write('H');
            out.flush();
            never.await(100, TimeUnit.MILLISECONDS);
        }
    }

    @Test
    void aHeadThatTricklesIsEndedAtTheDeadline() throws Exception {
        assertOpenEndsAtTheDeadline(StreamingUpstreamTimeTest::trickle, "http://station.example.com/");
    }

    @Test
    void aHandshakeThatNeverAnswersIsEndedAtTheDeadline() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        closing.add(done::countDown);
        assertOpenEndsAtTheDeadline(out -> done.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS),
            "https://station.example.com/");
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
