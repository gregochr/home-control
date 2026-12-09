package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.event;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Subscription leases, backoffs and the lapsing list on the two clocks (ADR-0025). The wall clock is stepped by an
 * hour either way while the ticker, coupled to it, only moves forwards with {@code advance}; a step with the ticker
 * standing still is also what a suspended host looks like to the link, because CLOCK_MONOTONIC stops while the speaker
 * goes on counting the lease. A lease has ended when either clock has passed it: a forward step costs at most an early,
 * harmless resubscribe, and a backward step cannot keep a lapsed lease alive.
 *
 * <p>Regression pins, which also pass on the wall-clock code they replaced (they guard the either-clock rule and the
 * boundaries): the lease boundary, the forward step that does not reach the lease, the suspend, the lapsing SID one
 * nanosecond before the ticker passes it, and the lapsing and shutdown cases on the wall clock. The "still
 * unsubscribed" cases (a lapsing SID, a dropped entry and a shutdown one nanosecond before the lease ends) are the
 * controls for the "never unsubscribed" ones.
 */
class SubscriptionExpiryStepTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration LEASE = Duration.ofSeconds(60);
    private static final Duration NANO = Duration.ofNanos(1);
    private static final Answer FIVE_HUNDRED = new Answer(500, "", Map.of());

    private final ManualClock clock = new ManualClock();
    private SubHarness h;

    @BeforeEach
    void start() {
        clock.coupleTicker(new ManualTicker());
        h = new SubHarness(TestTimings.of(Duration.ofSeconds(20), Duration.ofSeconds(2), Duration.ofSeconds(1),
            Duration.ofSeconds(4)), Runnable::run, clock);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    private void stepWallClock(Duration by) {
        clock.jumpTo(clock.instant().plus(by));
    }

    private int subscribes() {
        return h.seen("SUBSCRIBE").size();
    }

    @Test
    void aLeaseEndsOnTheTickerExactlyAtItsEndAndNotOneNanosecondBefore() {
        h.grant(SID_1, 60);
        h.ensure();
        clock.advance(LEASE.minus(NANO));
        h.manager.sweep();
        assertThat(subscribes()).as("1 ns before").isEqualTo(1);
        clock.advance(NANO);
        h.manager.sweep();
        assertThat(subscribes()).as("exactly at").isEqualTo(2);
    }

    @Test
    void aWallClockStepForwardsThatDoesNotReachTheLeaseCostsNothing() {
        h.grant(SID_1, 86_400);
        h.ensure();
        stepWallClock(HOUR);
        h.manager.sweep();
        assertThat(subscribes()).isEqualTo(1);
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void aSuspendThatLetsTheWallClockPassTheLeaseWhileTheTickerStandsStillIsSweptAndSubscribedAgain() {
        h.grant(SID_1, 1800);
        h.ensure();
        stepWallClock(Duration.ofSeconds(1800).minus(NANO));
        h.manager.sweep();
        assertThat(subscribes()).as("1 ns before the wall-clock end").isEqualTo(1);
        stepWallClock(NANO);
        h.manager.sweep();
        assertThat(subscribes()).as("exactly at the wall-clock end, though the ticker has not moved").isEqualTo(2);
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
    }

    @Test
    void aWallClockStepBackwardsDoesNotKeepALeaseThatTheTickerHasPassed() {
        h.grant(SID_1, 60);
        h.ensure();
        stepWallClock(HOUR.negated());
        clock.advance(LEASE.minus(NANO));
        h.manager.sweep();
        assertThat(subscribes()).as("1 ns before").isEqualTo(1);
        clock.advance(NANO);
        h.manager.sweep();
        assertThat(subscribes()).as("exactly at, though the wall clock is an hour short of it").isEqualTo(2);
    }

    @Test
    void aFailedSubscribesBackoffIsNotCutShortByAForwardStep() {
        h.speaker.always(FakeSpeaker.subscribe(PATH), FIVE_HUNDRED);
        h.ensure();
        stepWallClock(HOUR);
        h.ensure();
        assertThat(subscribes()).as("the backoff has not run its second").isEqualTo(1);
        clock.advance(Duration.ofSeconds(1).minus(NANO));
        h.ensure();
        assertThat(subscribes()).as("1 ns before").isEqualTo(1);
        clock.advance(NANO);
        h.ensure();
        assertThat(subscribes()).as("exactly at").isEqualTo(2);
    }

    @Test
    void aFailedSubscribesBackoffIsNotHeldByABackwardStep() {
        h.speaker.always(FakeSpeaker.subscribe(PATH), FIVE_HUNDRED);
        h.ensure();
        stepWallClock(HOUR.negated());
        clock.advance(Duration.ofSeconds(1).minus(NANO));
        h.ensure();
        assertThat(subscribes()).as("1 ns before").isEqualTo(1);
        clock.advance(NANO);
        h.ensure();
        assertThat(subscribes()).as("exactly at, though the wall clock is an hour short of it").isEqualTo(2);
    }

    /** A renewal at 80% that the speaker refuses, leaving SID_1 lapsing with 360 s of its lease to run. */
    private void lapse() {
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(403, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
    }

    @Test
    void aLapsingSidIsStillUnsubscribedOneNanosecondBeforeTheTickerPassesItAfterABackwardStep() {
        lapse();
        stepWallClock(HOUR.negated());
        clock.advance(Duration.ofSeconds(360).minus(NANO));
        h.manager.sweep();
        h.ensure();
        assertThat(h.unsubscribedSids()).as("1 ns before its lease ends").containsExactly(SID_1);
    }

    @Test
    void aSweptLapsingSidWhoseLeaseTheTickerHasPassedIsNeverUnsubscribedWhateverTheWallClockSays() {
        lapse();
        stepWallClock(HOUR.negated());
        clock.advance(Duration.ofSeconds(360));
        h.manager.sweep();
        h.ensure();
        assertThat(h.unsubscribedSids()).as("exactly at its end").isEmpty();
    }

    @Test
    void aLapsingSidWhoseLeaseTheWallClockHasPassedIsForgottenToo() {
        lapse();
        stepWallClock(Duration.ofSeconds(360));
        h.manager.sweep();
        h.ensure();
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    @Test
    void shutdownUnsubscribesALapsingSidOnlyWhileNeitherClockHasPassedItsLease() {
        lapse();
        stepWallClock(Duration.ofSeconds(360).minus(NANO));
        h.manager.closeAndUnsubscribe();
        assertThat(h.unsubscribedSids()).as("1 ns before the wall-clock end").containsExactly(SID_1);
    }

    @Test
    void shutdownLeavesALapsingSidTheWallClockHasPassedToExpire() {
        lapse();
        stepWallClock(Duration.ofSeconds(360));
        h.manager.closeAndUnsubscribe();
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    @Test
    void shutdownLeavesALapsingSidTheTickerHasPassedToExpireWhateverTheWallClockSays() {
        lapse();
        stepWallClock(HOUR.negated());
        clock.advance(Duration.ofSeconds(360));
        h.manager.closeAndUnsubscribe();
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    @Test
    void aLapsingSidWhoseLeaseTheTickerHasPassedIsNotUnsubscribedByASubscribeThatComesBeforeTheSweep() {
        lapse();
        stepWallClock(HOUR.negated());
        clock.advance(Duration.ofSeconds(360));
        h.ensure();
        assertThat(subscribes()).as("the entry subscribed again").isEqualTo(3);
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    @Test
    void aLapsingSidTheTickerHasNotPassedIsStillUnsubscribedByASubscribeWithNoSweep() {
        lapse();
        stepWallClock(HOUR.negated());
        clock.advance(Duration.ofSeconds(360).minus(NANO));
        h.ensure();
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
    }

    @Test
    void aSuspendThatPassesALapsingSidsLeaseOnTheWallClockStopsASubscribeBeforeTheSweepUnsubscribingIt() {
        lapse();
        stepWallClock(Duration.ofSeconds(360));
        h.ensure();
        assertThat(subscribes()).isEqualTo(3);
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    /** SID_1 is live on the audio key, and the player is still wanted at the same address under another key. */
    private void syncAwayFromTheLiveKey() {
        h.grant(SID_1, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        SubscriptionManager.Want want = new SubscriptionManager.Want(h.address(), 1);
        LinkKey other = new LinkKey(SubHarness.PLAYER, EventService.RENDERING_CONTROL);
        h.manager.sync(Map.of(other, want), Set.of(other));
    }

    @Test
    void droppingAnEntryWithAReleaseDoesNotUnsubscribeALiveSidWhoseWallClockLeaseHasPassed() {
        h.grant(SID_1, 1800);
        h.ensure();
        stepWallClock(Duration.ofSeconds(1800));
        syncAwayFromTheLiveKey();
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    @Test
    void droppingAnEntryWithAReleaseDoesNotUnsubscribeALiveSidWhoseLeaseTheTickerHasPassed() {
        h.grant(SID_1, 1800);
        h.ensure();
        stepWallClock(HOUR.negated());
        clock.advance(Duration.ofSeconds(1800));
        syncAwayFromTheLiveKey();
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    @Test
    void droppingAnEntryWithAReleaseStillUnsubscribesALiveSidWhoseLeaseHasNotEnded() {
        h.grant(SID_1, 1800);
        h.ensure();
        stepWallClock(Duration.ofSeconds(1800).minus(NANO));
        syncAwayFromTheLiveKey();
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
    }

    @Test
    void shutdownLeavesALiveSidWhoseWallClockLeaseHasPassedToExpire() {
        h.grant(SID_1, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        stepWallClock(Duration.ofSeconds(1800));
        h.manager.closeAndUnsubscribe();
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    @Test
    void shutdownLeavesALiveSidWhoseLeaseTheTickerHasPassedToExpireWhateverTheWallClockSays() {
        h.grant(SID_1, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        stepWallClock(HOUR.negated());
        clock.advance(Duration.ofSeconds(1800));
        h.manager.closeAndUnsubscribe();
        assertThat(h.unsubscribedSids()).isEmpty();
    }

    @Test
    void shutdownStillUnsubscribesALiveSidOneNanosecondBeforeItsLeaseEnds() {
        h.grant(SID_1, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        stepWallClock(Duration.ofSeconds(1800).minus(NANO));
        h.manager.closeAndUnsubscribe();
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
    }
}
