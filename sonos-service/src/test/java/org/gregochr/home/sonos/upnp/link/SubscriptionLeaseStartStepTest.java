package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A lease is counted from the moment the SUBSCRIBE or renewal was sent, because that is when the speaker starts
 * counting. The speaker's answer is held while the coupled ticker (and the wall clock with it) moves on by the time
 * the call takes, and the lease must still end that long before a lease counted from the answer would.
 */
class SubscriptionLeaseStartStepTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final Duration LEASE = Duration.ofSeconds(60);
    private static final Duration CALL = Duration.ofSeconds(5);
    private static final Duration NANO = Duration.ofNanos(1);

    private final ManualClock clock = new ManualClock();
    private final CountDownLatch gate = new CountDownLatch(1);
    private SubHarness h;

    @BeforeEach
    void start() {
        clock.coupleTicker(new ManualTicker());
        h = new SubHarness(TestTimings.normal(), Executors.newVirtualThreadPerTaskExecutor(), clock);
    }

    @AfterEach
    void stop() {
        gate.countDown();
        h.close();
    }

    /** Sends a SUBSCRIBE whose answer is held, lets the call take {@code CALL}, then lets the answer through. */
    private void subscribeSlowly() throws InterruptedException {
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 60)));
        h.ensure();
        h.speaker.awaitRequest();
        clock.advance(CALL);
        gate.countDown();
        Eventually.await("the subscription to be active", () -> h.manager.activeCount() == 1);
    }

    @Test
    void aSubscribeLeaseEndsOnTheTickerALeaseAfterTheMomentTheRequestWasSent() throws InterruptedException {
        subscribeSlowly();
        clock.advance(LEASE.minus(CALL).minus(NANO));
        h.manager.sweep();
        assertThat(h.manager.lookup(h.token(0))).as("1 ns before: still subscribed").isPresent();
        clock.advance(NANO);
        h.manager.sweep();
        assertThat(h.manager.lookup(h.token(0))).as("exactly at, a lease after the request, not the answer").isEmpty();
    }

    @Test
    void aSubscribeLeaseEndsOnTheWallClockALeaseAfterTheMomentTheRequestWasSent() throws InterruptedException {
        subscribeSlowly();
        clock.jumpTo(clock.instant().plus(LEASE.minus(CALL).minus(NANO)));
        h.manager.sweep();
        assertThat(h.manager.lookup(h.token(0))).as("1 ns before: still subscribed").isPresent();
        clock.jumpTo(clock.instant().plus(NANO));
        h.manager.sweep();
        assertThat(h.manager.lookup(h.token(0))).as("exactly at").isEmpty();
    }

    @Test
    void aRenewalLeaseEndsALeaseAfterTheMomentTheRenewalWasSent() throws InterruptedException {
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 60));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 60)));
        h.ensure();
        Eventually.await("the subscription to be active", () -> h.manager.activeCount() == 1);
        h.scheduler.advance(Duration.ofSeconds(48));
        h.speaker.awaitRequest();
        h.speaker.awaitRequest();
        clock.advance(CALL);
        gate.countDown();
        Eventually.await("the renewal to be answered", () -> h.manager.inFlight() == 0);
        clock.advance(LEASE.minus(CALL).minus(NANO));
        h.manager.sweep();
        assertThat(h.manager.lookup(h.token(0))).as("1 ns before: still subscribed").isPresent();
        clock.advance(NANO);
        h.manager.sweep();
        assertThat(h.manager.lookup(h.token(0))).as("exactly at, a lease after the renewal was sent").isEmpty();
    }
}
