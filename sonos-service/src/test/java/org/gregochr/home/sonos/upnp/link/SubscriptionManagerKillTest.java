package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.event;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.sonos.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Behaviours of the subscription state table that other tests only touch: each is pinned by what it changes. */
class SubscriptionManagerKillTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";

    private SubHarness h;

    private void direct() {
        h = new SubHarness(TestTimings.normal(), false);
    }

    private void threaded(Duration shutdownBudget) {
        h = new SubHarness(TestTimings.of(Duration.ofSeconds(20), shutdownBudget, Duration.ofSeconds(1),
            Duration.ofMinutes(5)), true);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    // ---- ensure and shutdown ----

    @Test
    void ensureAfterShutdownSendsNothing() {
        direct();
        assertThat(h.manager.closed()).isFalse();
        h.grant(SID_1, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.closeAndUnsubscribe();
        int subscribes = h.seen("SUBSCRIBE").size();

        assertThat(h.manager.closed()).isTrue();

        h.manager.ensure(KEY, h.address(), 1);

        assertThat(h.seen("SUBSCRIBE")).hasSize(subscribes);
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.manager.entryCount()).as("no entry is begun after shutdown").isZero();
    }

    @Test
    void aSecondShutdownDoesNotGiveLateUnsubscribesANewBudget() throws Exception {
        threaded(Duration.ofMillis(300));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the SUBSCRIBE", () -> h.seen("SUBSCRIBE").size() == 1);
        h.manager.closeAndUnsubscribe();
        h.clock.advance(Duration.ofHours(1));

        h.manager.closeAndUnsubscribe();
        gate.countDown();
        Eventually.await("the SUBSCRIBE to come back", () -> h.manager.inFlight() == 0);

        assertThat(h.seen("UNSUBSCRIBE")).as("the budget of the first shutdown is long gone").isEmpty();
    }

    // ---- silence ----

    private void active() {
        h.grant(SID_1, 1800);
        h.ensure();
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void anEntryThatHasHeardNothingInTimeIsFlaggedSilentOnceAndAFullReadIsAsked() {
        direct();
        active();

        h.manager.checkInitial(KEY, 1);
        h.manager.checkInitial(KEY, 1);

        assertThat(h.manager.anySilent()).isTrue();
        assertThat(h.fullReads).containsExactly(KEY);
        assertThat(h.silenceChanges).hasValue(1);
    }

    @Test
    void anEntryThatHasHeardIsNotFlaggedSilent() {
        direct();
        active();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        int changes = h.silenceChanges.get();

        h.manager.checkInitial(KEY, 1);

        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.fullReads).isEmpty();
        assertThat(h.silenceChanges).hasValue(changes);
    }

    @Test
    void aCheckForAnotherGenerationOrAnUnknownKeyFlagsNothing() {
        direct();
        active();

        h.manager.checkInitial(KEY, 99);
        h.manager.checkInitial(new LinkKey(SubHarness.PLAYER, org.gregochr.home.sonos.device.EventService.RENDERING_CONTROL),
            1);

        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.fullReads).isEmpty();
    }

    @Test
    void aCheckWhileTheSubscribeIsStillInFlightFlagsNothing() {
        threaded(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.ensure();
        Eventually.await("the SUBSCRIBE", () -> h.seen("SUBSCRIBE").size() == 1);

        h.manager.checkInitial(KEY, 1);

        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.fullReads).isEmpty();
        gate.countDown();
    }

    @Test
    void replacingASilentEntryTellsTheOwnerThatItsSilenceEnded() {
        direct();
        active();
        h.manager.checkInitial(KEY, 1);
        assertThat(h.silenceChanges).hasValue(1);

        h.manager.ensure(KEY, h.address(), 2);

        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.silenceChanges).hasValue(2);
    }

    @Test
    void anExpiredSilentEntryTellsTheOwnerThatItsSilenceEnded() {
        direct();
        active();
        h.manager.checkInitial(KEY, 1);
        assertThat(h.silenceChanges).hasValue(1);
        h.clock.advance(Duration.ofSeconds(1801));

        h.manager.sweep();

        assertThat(h.silenceChanges).hasValue(2);
        assertThat(h.manager.anySilent()).isFalse();
    }

    // ---- failed SUBSCRIBEs leave the entry absent ----

    @Test
    void aSubscribeAnswered403LeavesTheEntryAbsentWithNoRetry() {
        direct();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(403, "", Map.of()));

        h.ensure();

        assertThat(h.manager.lookup(h.token(0))).isEmpty();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    // ---- renewals ----

    @Test
    void aGrantedRenewalReplacesTheRenewTimerInsteadOfAddingOne() {
        direct();
        active();
        int timers = h.scheduler.pendingTasks();

        h.manager.renew(KEY, 1);

        assertThat(h.manager.activeCount()).isEqualTo(1);
        assertThat(h.scheduler.pendingTasks()).isEqualTo(timers);
    }

    @Test
    void aRenewalThatMovesToANewSidStartsTheInitialEventWaitAgain() {
        direct();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        // The first SID's own wait ends with nothing to report, because it has been heard from.
        h.scheduler.advance(Duration.ofSeconds(11));
        assertThat(h.manager.anySilent()).isFalse();
        h.manager.renew(KEY, 1);
        h.fullReads.clear();
        int changes = h.silenceChanges.get();

        h.scheduler.advance(Duration.ofSeconds(9));
        assertThat(h.manager.anySilent()).as("the new wait has not ended").isFalse();
        h.scheduler.advance(Duration.ofSeconds(2));

        assertThat(h.manager.anySilent()).as("no event came from the new SID in time").isTrue();
        assertThat(h.fullReads).containsExactly(KEY);
        assertThat(h.silenceChanges).hasValue(changes + 1);
    }

    @Test
    void aRenewalThatMovesToANewSidWithAHeldEventOfAnEntryThatWasNotSilentTellsNobody() {
        threaded(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_2, 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        int changes = h.silenceChanges.get();
        h.manager.renew(KEY, 1);
        Eventually.await("the renewal", () -> h.seen("SUBSCRIBE").size() == 2);
        h.manager.deliver(h.token(0), event(SID_2, 0));

        gate.countDown();
        Eventually.await("the adoption", () -> h.sink().applied.size() == 1);

        assertThat(h.silenceChanges.get()).isEqualTo(changes);
    }

    @Test
    void aRenewalForAnUnknownKeyOrAnotherGenerationSendsNothing() {
        direct();
        active();
        int subscribes = h.seen("SUBSCRIBE").size();

        h.manager.renew(new LinkKey(SubHarness.PLAYER, org.gregochr.home.sonos.device.EventService.RENDERING_CONTROL),
            1);
        h.manager.renew(KEY, 99);

        assertThat(h.seen("SUBSCRIBE")).hasSize(subscribes);
    }

    @Test
    void anExpiredEntryThatWasNotSilentTellsNobody() {
        direct();
        active();
        int changes = h.silenceChanges.get();
        h.clock.advance(Duration.ofSeconds(1801));

        h.manager.sweep();

        assertThat(h.silenceChanges).hasValue(changes);
    }

    @Test
    void aRenewalThatMovesToANewSidWhoseFirstEventWasHeldIsNotSilent() {
        threaded(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_2, 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.checkInitial(KEY, 1);
        assertThat(h.manager.anySilent()).isTrue();
        int changes = h.silenceChanges.get();
        h.manager.renew(KEY, 1);
        Eventually.await("the renewal", () -> h.seen("SUBSCRIBE").size() == 2);
        h.manager.deliver(h.token(0), event(SID_2, 0));

        gate.countDown();
        Eventually.await("the adoption", () -> h.sink().applied.size() == 1);

        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.silenceChanges.get()).isEqualTo(changes + 1);
    }
}
