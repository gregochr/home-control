package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RawHttp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * How long the listener's permits have been exhausted, on the monotonic ticker. A step of the wall clock forwards must
 * not fail the liveness check (the watchdog would halt the process for a listener that is merely busy), and a step
 * backwards must not hide a listener that has been stuck. The wall clock is stepped by an hour while the ticker,
 * coupled to it, only moves with {@code advance}.
 *
 * <p>{@link #everyPermitTakenButNobodyRefusedIsNotStuckHoweverLongItLasts()} is a regression pin: it also passes on
 * the wall-clock code.
 */
class NotifyListenerExhaustionStepTest {

    private static final String TOKEN = "0123456789abcdef0123456789abcdef";
    private static final String SID = "uuid:FAKE-SID-1";
    private static final LinkKey KEY = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);
    private static final Duration LIMIT = Duration.ofSeconds(60);
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration NANO = Duration.ofNanos(1);

    private final AtomicInteger lookups = new AtomicInteger();
    private final ManualClock clock = new ManualClock();
    private NotifyListener listener;
    private String promised;

    @BeforeEach
    void startWithOnePermit() throws IOException {
        clock.coupleTicker(new ManualTicker());
        NotifyListener.Target target = new NotifyListener.Target() {
            @Override
            public Optional<TokenInfo> lookup(String token) {
                lookups.incrementAndGet();
                return Optional.of(new TokenInfo(KEY, new InetSocketAddress(InetAddress.getLoopbackAddress(), 1400),
                    SID));
            }

            @Override
            public void deliver(String token, Lane.Event event) {
                // Nothing listens: only the permits matter here.
            }

            @Override
            public void gap(LinkKey key) {
                // Nothing listens.
            }
        };
        listener = new NotifyListener(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), this::host,
            () -> List.of(InetAddress.getLoopbackAddress()), target, TestTimings.normal().withListenerBounds(1, 1000),
            clock.ticker());
        listener.start();
        promised = RawHttp.request("NOTIFY", "/notify/" + TOKEN, "Host: " + host().orElseThrow(), "NT: upnp:event",
            "NTS: upnp:propchange", "SID: " + SID, "SEQ: 3", "Content-Length: 4");
    }

    @AfterEach
    void stop() {
        listener.stop();
    }

    private Optional<String> host() {
        return Optional.of(InetAddress.getLoopbackAddress().getHostAddress() + ":" + listener.port());
    }

    private void stepWallClock(Duration by) {
        clock.jumpTo(clock.instant().plus(by));
    }

    /** One request holds the only permit while a second is refused, which starts the exhaustion. */
    private void exhaust(RawHttp first, RawHttp second) {
        first.send(promised);
        Eventually.await("the handler to hold the permit", () -> lookups.get() == 1);
        assertThat(second.send(promised).status()).isEqualTo(503);
    }

    @Test
    void aStepForwardsDoesNotFailTheCheckForAListenerThatHasBeenExhaustedForASecond() {
        try (RawHttp first = new RawHttp(listener.port()); RawHttp second = new RawHttp(listener.port())) {
            exhaust(first, second);
            clock.advance(Duration.ofSeconds(1));
            stepWallClock(HOUR);
            assertThat(listener.liveness()).isEqualTo(Liveness.OK);
            first.send("body");
            assertThat(first.status()).isEqualTo(200);
        }
    }

    @Test
    void everyPermitTakenButNobodyRefusedIsNotStuckHoweverLongItLasts() {
        try (RawHttp first = new RawHttp(listener.port())) {
            first.send(promised);
            Eventually.await("the handler to hold the permit", () -> lookups.get() == 1);
            clock.advance(LIMIT.multipliedBy(10));
            stepWallClock(HOUR);
            assertThat(listener.liveness()).isEqualTo(Liveness.OK);
            first.send("body");
            assertThat(first.status()).isEqualTo(200);
        }
    }

    @Test
    void aStepBackwardsDoesNotHideAListenerThatHasBeenExhaustedForLongerThanTheLimit() {
        try (RawHttp first = new RawHttp(listener.port()); RawHttp second = new RawHttp(listener.port())) {
            exhaust(first, second);
            stepWallClock(HOUR.negated());
            clock.advance(LIMIT);
            assertThat(listener.liveness()).as("exactly at the limit").isEqualTo(Liveness.OK);
            clock.advance(NANO);
            assertThat(listener.liveness().healthy()).as("1 ns past it").isFalse();
            first.send("body");
            assertThat(first.status()).isEqualTo(200);
        }
    }

    @Test
    void aFreePermitStartsTheCountAgainOnTheTicker() {
        try (RawHttp first = new RawHttp(listener.port()); RawHttp second = new RawHttp(listener.port())) {
            exhaust(first, second);
            clock.advance(LIMIT.plusSeconds(1));
            assertThat(listener.liveness().healthy()).isFalse();
            first.send("body");
            assertThat(first.status()).isEqualTo(200);
        }
        Eventually.await("the permit to come back", () -> listener.liveness().healthy());
        try (RawHttp third = new RawHttp(listener.port()); RawHttp fourth = new RawHttp(listener.port())) {
            lookups.set(0);
            exhaust(third, fourth);
            stepWallClock(HOUR.negated());
            clock.advance(LIMIT);
            assertThat(listener.liveness()).as("a new count, 60 s on the ticker").isEqualTo(Liveness.OK);
            clock.advance(NANO);
            assertThat(listener.liveness().healthy()).isFalse();
            third.send("body");
            assertThat(third.status()).isEqualTo(200);
        }
    }
}
