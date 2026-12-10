package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.RawHttp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The listener over a real loopback socket: wiring of every status, the permits, the caps, start and stop. */
class NotifyListenerTest {

    private static final String TOKEN = "0123456789abcdef0123456789abcdef";
    private static final String SID = "uuid:FAKE-SID-1";
    private static final LinkKey KEY = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);

    /** The subscriptions, as far as the listener sees them. */
    private static final class Target implements NotifyListener.Target {
        private final InetAddress player = InetAddress.getLoopbackAddress();
        private final List<Lane.Event> delivered = new CopyOnWriteArrayList<>();
        private final List<LinkKey> gaps = new CopyOnWriteArrayList<>();
        private final AtomicInteger lookups = new AtomicInteger();

        @Override
        public Optional<TokenInfo> lookup(String token) {
            lookups.incrementAndGet();
            return token.equals(TOKEN)
                ? Optional.of(new TokenInfo(KEY, new InetSocketAddress(player, 1400), SID)) : Optional.empty();
        }

        @Override
        public void deliver(String token, Lane.Event event) {
            delivered.add(event);
        }

        @Override
        public void gap(LinkKey key) {
            gaps.add(key);
        }
    }

    private final Target target = new Target();
    private final ManualClock clock = new ManualClock();
    private NotifyListener listener;

    private void start(int permits, int maxBody) {
        LinkTimings timings = TestTimings.normal().withListenerBounds(permits, maxBody);
        listener = new NotifyListener(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), this::host,
            () -> List.of(InetAddress.getLoopbackAddress()), target, timings, clock.ticker());
        try {
            listener.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void startDefault() {
        start(32, 1000);
    }

    @AfterEach
    void stop() {
        listener.stop();
    }

    private Optional<String> host() {
        return Optional.of(InetAddress.getLoopbackAddress().getHostAddress() + ":" + listener.port());
    }

    private String hostHeader() {
        return "Host: " + host().orElseThrow();
    }

    private String notify(String path, String body, String... extra) {
        String[] lines = new String[6 + extra.length];
        lines[0] = hostHeader();
        lines[1] = "NT: upnp:event";
        lines[2] = "NTS: upnp:propchange";
        lines[3] = "SID: " + SID;
        lines[4] = "SEQ: 3";
        lines[5] = "Content-Length: " + body.length();
        System.arraycopy(extra, 0, lines, 6, extra.length);
        return RawHttp.request("NOTIFY", path, lines) + body;
    }

    private int status(String request) {
        try (RawHttp http = new RawHttp(listener.port())) {
            return http.send(request).status();
        }
    }

    @Test
    void aGoodNotifyIsAnsweredAndDeliveredWithItsSidSeqAndBody() {
        assertThat(status(notify("/notify/" + TOKEN, "<e:propertyset/>"))).isEqualTo(200);
        Eventually.await("the delivery", () -> !target.delivered.isEmpty());
        Lane.Event event = target.delivered.get(0);
        assertThat(event.sid()).isEqualTo(SID);
        assertThat(event.seq()).isEqualTo(3);
        assertThat(event.body()).isEqualTo("<e:propertyset/>");
    }

    @Test
    void everyCheckFailureIsAnsweredWithItsStatus() {
        assertThat(status(RawHttp.request("GET", "/notify/" + TOKEN, hostHeader()))).isEqualTo(405);
        assertThat(status(notify("/notify/short", ""))).isEqualTo(404);
        assertThat(status(notify("/notify/" + TOKEN, "").replace("Host: ", "Host: x"))).isEqualTo(403);
        assertThat(status(notify("/notify/" + TOKEN, "").replace("SEQ: 3", "SEQ: abc"))).isEqualTo(400);
        assertThat(status(notify("/notify/" + "f".repeat(32), ""))).isEqualTo(412);
        assertThat(target.delivered).isEmpty();
    }

    @Test
    void aContentLengthOverTheCapIs413WithoutReadingAndIsAGapOnAVerifiedSubscription() {
        try (LogCapture log = new LogCapture()) {
            String request = RawHttp.request("NOTIFY", "/notify/" + TOKEN, hostHeader(), "NT: upnp:event",
                "NTS: upnp:propchange", "SID: " + SID, "SEQ: 3", "Content-Length: 1001");
            assertThat(status(request)).isEqualTo(413);
            assertThat(target.gaps).containsExactly(KEY);
            assertThat(log.everything()).anyMatch(line -> line.contains("1001"))
                .noneMatch(line -> line.contains(TOKEN) || line.contains(SID));
        }
    }

    @Test
    void aContentLengthOverTheCapFromAnUnverifiedSenderIsNotAGap() {
        String request = RawHttp.request("NOTIFY", "/notify/" + "f".repeat(32), hostHeader(), "NT: upnp:event",
            "NTS: upnp:propchange", "SID: " + SID, "SEQ: 3", "Content-Length: 1001");
        assertThat(status(request)).isEqualTo(412);
        assertThat(target.gaps).isEmpty();
    }

    @Test
    void aChunkedBodyOverTheCapIs413AndAGapAndOneUnderItIsDelivered() {
        String over = "x".repeat(1001);
        String chunkedOver = RawHttp.request("NOTIFY", "/notify/" + TOKEN, hostHeader(), "NT: upnp:event",
            "NTS: upnp:propchange", "SID: " + SID, "SEQ: 3", "Transfer-Encoding: chunked")
            + Integer.toHexString(over.length()) + "\r\n" + over + "\r\n0\r\n\r\n";
        assertThat(status(chunkedOver)).isEqualTo(413);
        assertThat(target.gaps).containsExactly(KEY);
        String under = "<e:propertyset/>";
        String chunkedUnder = RawHttp.request("NOTIFY", "/notify/" + TOKEN, hostHeader(), "NT: upnp:event",
            "NTS: upnp:propchange", "SID: " + SID, "SEQ: 4", "Transfer-Encoding: chunked")
            + Integer.toHexString(under.length()) + "\r\n" + under + "\r\n0\r\n\r\n";
        assertThat(status(chunkedUnder)).isEqualTo(200);
        Eventually.await("the delivery", () -> !target.delivered.isEmpty());
        assertThat(target.delivered.get(0).body()).isEqualTo(under);
    }

    @Test
    void aBodyExactlyAtTheCapIsDelivered() {
        assertThat(status(notify("/notify/" + TOKEN, "y".repeat(1000)))).isEqualTo(200);
        Eventually.await("the delivery", () -> !target.delivered.isEmpty());
    }

    @Test
    void whenEveryPermitIsTakenTheNextRequestGets503AtOnceAndTheLivenessCheckNotesIt() {
        listener.stop();
        start(2, 1000);
        // Two requests are promised a body and then left waiting, so each holds its permit.
        String promised = RawHttp.request("NOTIFY", "/notify/" + TOKEN, hostHeader(), "NT: upnp:event",
            "NTS: upnp:propchange", "SID: " + SID, "SEQ: 3", "Content-Length: 4");
        try (RawHttp first = new RawHttp(listener.port()); RawHttp second = new RawHttp(listener.port())) {
            first.send(promised);
            second.send(promised);
            Eventually.await("both handlers to hold a permit", () -> target.lookups.get() == 2);
            try (RawHttp third = new RawHttp(listener.port())) {
                assertThat(third.send(promised).status()).isEqualTo(503);
                assertThat(third.headers()).containsEntry("connection", "close");
            }
            assertThat(listener.liveness()).isEqualTo(Liveness.OK);
            clock.advance(Duration.ofSeconds(61));
            assertThat(listener.liveness().healthy()).isFalse();
            first.send("body");
            second.send("body");
            assertThat(first.status()).isEqualTo(200);
            assertThat(second.status()).isEqualTo(200);
        }
        Eventually.await("the permits to come back", () -> listener.liveness().healthy());
        assertThat(status(notify("/notify/" + TOKEN, "ok"))).isEqualTo(200);
    }

    @Test
    void noPermitForUnderSixtySecondsIsStillHealthy() {
        listener.stop();
        start(1, 1000);
        String promised = RawHttp.request("NOTIFY", "/notify/" + TOKEN, hostHeader(), "NT: upnp:event",
            "NTS: upnp:propchange", "SID: " + SID, "SEQ: 3", "Content-Length: 4");
        try (RawHttp first = new RawHttp(listener.port()); RawHttp second = new RawHttp(listener.port())) {
            first.send(promised);
            Eventually.await("the handler to hold the permit", () -> target.lookups.get() == 1);
            assertThat(second.send(promised).status()).isEqualTo(503);
            clock.advance(Duration.ofSeconds(60));
            assertThat(listener.liveness()).isEqualTo(Liveness.OK);
            first.send("body");
            assertThat(first.status()).isEqualTo(200);
        }
    }

    @Test
    void startingTwiceIsHarmlessAndStoppingTwiceToo() throws IOException {
        int port = listener.port();
        listener.start();
        assertThat(listener.port()).isEqualTo(port);
        assertThat(listener.running()).isTrue();
        assertThat(listener.liveness()).isEqualTo(Liveness.OK);
        listener.stop();
        listener.stop();
        assertThat(listener.running()).isFalse();
        assertThat(listener.liveness().healthy()).isFalse();
    }

    @Test
    void aStoppedListenerCanBeStartedAgain() throws IOException {
        listener.stop();
        listener.start();
        assertThat(listener.running()).isTrue();
        assertThat(status(notify("/notify/" + TOKEN, "ok"))).isEqualTo(200);
    }

    @Test
    void anAddressThatCannotBeBoundFailsToStart() {
        NotifyListener bad = new NotifyListener(new InetSocketAddress(Ip.doc(1), 0), this::host, List::of, target,
            TestTimings.normal(), clock.ticker());
        assertThatThrownBy(bad::start).isInstanceOf(IOException.class);
        assertThat(bad.running()).isFalse();
    }
}
