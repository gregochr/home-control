package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PLAYER;
import static org.gregochr.home.sonos.upnp.link.SubHarness.event;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What the subscription state table does when a SUBSCRIBE or a renewal does not simply succeed. */
class SubscriptionManagerFailureTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final Answer FIVE_HUNDRED = new Answer(500, "", Map.of());

    private SubHarness h;

    private void start(LinkTimings timings) {
        h = new SubHarness(timings, false);
    }

    private void startNormal() {
        start(TestTimings.of(Duration.ofSeconds(20), Duration.ofSeconds(2), Duration.ofSeconds(1),
            Duration.ofSeconds(4)));
    }

    private void startShortCalls() {
        start(TestTimings.of(Duration.ofMillis(400), Duration.ofSeconds(2), Duration.ofSeconds(1),
            Duration.ofMinutes(5)));
    }

    @AfterEach
    void stop() {
        h.close();
    }

    @Test
    void aFailedSubscribeIsRetriedWithABackoffThatDoublesUpToItsCap() {
        startNormal();
        h.speaker.always(FakeSpeaker.subscribe(PATH), FIVE_HUNDRED);
        h.ensure();
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        h.scheduler.advance(Duration.ofMillis(999));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        h.scheduler.advance(Duration.ofSeconds(2));
        assertThat(h.seen("SUBSCRIBE")).hasSize(3);
        h.scheduler.advance(Duration.ofSeconds(4));
        assertThat(h.seen("SUBSCRIBE")).hasSize(4);
        h.scheduler.advance(Duration.ofSeconds(3));
        assertThat(h.seen("SUBSCRIBE")).hasSize(4);
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(5);
    }

    @Test
    void aGrantResetsTheBackoffToItsMinimum() {
        startNormal();
        h.speaker.once(FakeSpeaker.subscribe(PATH), FIVE_HUNDRED);
        h.speaker.once(FakeSpeaker.subscribe(PATH), FIVE_HUNDRED);
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), FIVE_HUNDRED);
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.acceptUnsubscribe();
        h.ensure();
        h.scheduler.advance(Duration.ofSeconds(1));
        h.scheduler.advance(Duration.ofSeconds(2));
        assertThat(h.seen("SUBSCRIBE")).hasSize(3);
        h.manager.deliver(h.token(2), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        assertThat(h.seen("SUBSCRIBE")).hasSize(4);
        // The renewal failed with a 500: its SID is kept as lapsing, and the retry waits the minimum again.
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(5);
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
    }

    @Test
    void aSubscribeAnswered401Or403MarksTheApiDisabledAndIsNotRetried() {
        startNormal();
        h.health.reachable(PLAYER, h.health.mark(PLAYER));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(403, "", Map.of()));
        h.ensure();
        assertThat(h.health.status(PLAYER).apiDisabled()).isTrue();
        h.scheduler.advance(Duration.ofHours(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        assertThat(h.manager.activeCount()).isZero();
    }

    @Test
    void aSubscribeThatCannotConnectIsAHardFailureAndIsNotRetried() {
        startNormal();
        h.health.reachable(PLAYER, h.health.mark(PLAYER));
        h.speaker.close();
        h.ensure();
        assertThat(h.health.status(PLAYER).online()).isFalse();
        h.scheduler.advance(Duration.ofHours(1));
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.manager.lookup("anything")).isEmpty();
    }

    @Test
    void aSubscribeThatTimesOutIsRetriedAndTwoInARowLeaveThePlayerOnline() {
        startShortCalls();
        h.health.reachable(PLAYER, h.health.mark(PLAYER));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, FIVE_HUNDRED));
        h.ensure();
        assertThat(h.health.status(PLAYER).online()).isTrue();
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        assertThat(h.health.status(PLAYER).online()).isTrue();
    }

    @Test
    void aSubscribeAnswered412OrAnythingElseIsRetriedAndLeavesHealthAlone() {
        startNormal();
        h.health.reachable(PLAYER, h.health.mark(PLAYER));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(412, "", Map.of()));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(204, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.ensure();
        h.scheduler.advance(Duration.ofSeconds(1));
        h.scheduler.advance(Duration.ofSeconds(2));
        assertThat(h.seen("SUBSCRIBE")).hasSize(3);
        assertThat(h.manager.activeCount()).isEqualTo(1);
        assertThat(h.health.status(PLAYER).online()).isTrue();
    }

    @Test
    void aRenewalAnswered403KeepsTheOldSidAsLapsingAndUnsubscribesItOnTheNextGrant() {
        startNormal();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(403, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        assertThat(h.health.status(PLAYER).apiDisabled()).isTrue();
        assertThat(h.manager.activeCount()).isZero();
        // The old lease (1800 s) is still running 300 s later: that is what makes its SID worth unsubscribing.
        h.scheduler.advance(Duration.ofMinutes(5));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        h.ensure();
        assertThat(h.seen("SUBSCRIBE")).hasSize(3);
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
        assertThat(h.health.status(PLAYER).apiDisabled()).isFalse();
    }

    @Test
    void aRenewalThatCannotConnectIsAHardFailureAndIsNotRetried() {
        startNormal();
        h.grant(SID_1, 1800);
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.speaker.close();
        h.scheduler.advance(Duration.ofSeconds(1440));
        assertThat(h.health.status(PLAYER).online()).isFalse();
        assertThat(h.manager.activeCount()).isZero();
        h.scheduler.advance(Duration.ofHours(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        assertThat(h.health.status(PLAYER).online()).isFalse();
    }

    @Test
    void aRenewalThatTimesOutIsRetriedOnceAfterTheRetryWaitAndCanSucceed() {
        startShortCalls();
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, FIVE_HUNDRED));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        assertThat(h.health.status(PLAYER).online()).isTrue();
        h.scheduler.advance(Duration.ofSeconds(9));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(3);
        assertThat(h.manager.activeCount()).isEqualTo(1);
        assertThat(h.health.status(PLAYER).online()).isTrue();
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
    }

    @Test
    void aRenewalThatTimesOutTwiceLapsesAndSubscribesAgainAfterTheBackoff() {
        startShortCalls();
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, FIVE_HUNDRED));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, FIVE_HUNDRED));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        h.scheduler.advance(Duration.ofSeconds(10));
        assertThat(h.seen("SUBSCRIBE")).hasSize(3);
        assertThat(h.health.status(PLAYER).online()).isTrue();
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(4);
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
        assertThat(h.health.status(PLAYER).online()).isTrue();
    }

    @Test
    void aSubscriptionThatDeliversNothingIsReadInFullAndFlaggedSilentUntilAnEventArrives() {
        startNormal();
        h.grant(SID_1, 1800);
        h.ensure();
        h.scheduler.advance(Duration.ofSeconds(9));
        assertThat(h.manager.anySilent()).isFalse();
        h.scheduler.advance(Duration.ofSeconds(1));
        assertThat(h.fullReads).containsExactly(KEY);
        assertThat(h.manager.anySilent()).isTrue();
        assertThat(h.silenceChanges.get()).isEqualTo(1);
        h.manager.deliver(h.token(0), event(SID_1, 0));
        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.silenceChanges.get()).isEqualTo(2);
    }

    @Test
    void droppingASilentSubscriptionTellsTheOwner() {
        startNormal();
        h.grant(SID_1, 1800);
        h.ensure();
        h.scheduler.advance(Duration.ofSeconds(10));
        h.manager.sync(Map.of(), Set.of());
        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.silenceChanges.get()).isEqualTo(2);
    }

    @Test
    void aSubscriptionDroppedBeforeItsFirstEventIsNeverFlagged() {
        startNormal();
        h.grant(SID_1, 1800);
        h.ensure();
        h.manager.sync(Map.of(), Set.of());
        h.scheduler.advance(Duration.ofSeconds(10));
        assertThat(h.fullReads).isEmpty();
        assertThat(h.manager.anySilent()).isFalse();
    }

    @Test
    void aLapsingSidWhoseLeaseHasEndedIsForgottenAndNeverUnsubscribed() {
        startNormal();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(403, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        h.clock.advance(Duration.ofSeconds(360));
        h.manager.sweep();
        h.ensure();
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
    }

    @Test
    void aLapsingSidWhoseLeaseIsStillRunningIsUnsubscribedAtShutdown() {
        startNormal();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(403, "", Map.of()));
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        h.manager.closeAndUnsubscribe();
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
        assertThat(h.manager.closed()).isTrue();
    }
}
