package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Timers that fire although their entry has gone, been replaced or been closed (a cancel that came too late). The
 * timer entry points are called directly, on the first generation (the first {@code ensure} is always generation 1),
 * so what they do is decided by the state alone and never by when a thread runs.
 */
class SubscriptionManagerStaleTimerTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final long FIRST = 1;

    private SubHarness h;

    private void direct() {
        h = new SubHarness(TestTimings.normal(), false);
    }

    private void threaded() {
        h = new SubHarness(TestTimings.normal(), true);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    private void drop() {
        h.manager.sync(Map.of(), Set.of());
    }

    @Test
    void aRetryForADroppedEntryDoesNothing() {
        direct();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.ensure();
        drop();
        h.manager.retry(KEY, FIRST);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aRetryForAnOlderGenerationDoesNothing() {
        direct();
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.ensure();
        drop();
        h.ensure();
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        h.manager.retry(KEY, FIRST);
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }

    @Test
    void aRetryAfterShutdownDoesNothing() {
        direct();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.ensure();
        h.manager.closeAndUnsubscribe();
        h.manager.retry(KEY, FIRST);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void anInitialEventCheckForADroppedEntryFlagsNothing() {
        direct();
        h.grant(SID, 1800);
        h.ensure();
        drop();
        h.manager.checkInitial(KEY, FIRST);
        assertThat(h.fullReads).isEmpty();
        assertThat(h.silenceChanges.get()).isZero();
    }

    @Test
    void anInitialEventCheckAfterShutdownFlagsNothing() {
        direct();
        h.grant(SID, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.closeAndUnsubscribe();
        h.manager.checkInitial(KEY, FIRST);
        assertThat(h.fullReads).isEmpty();
    }

    @Test
    void aRenewalTimerForADroppedEntryDoesNothing() {
        direct();
        h.grant(SID, 1800);
        h.ensure();
        drop();
        h.manager.renew(KEY, FIRST);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aRenewalTimerAfterShutdownDoesNothing() {
        direct();
        h.grant(SID, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        h.manager.closeAndUnsubscribe();
        h.manager.renew(KEY, FIRST);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aRenewalTimerThatFiresWhileTheRenewalIsRunningStartsNoSecondOne() {
        threaded();
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID, 1800)));
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(KEY, FIRST);
        Eventually.await("the renewal to reach the speaker", () -> h.seen("SUBSCRIBE").size() == 2);
        assertThat(h.manager.inFlight()).isEqualTo(1);
        h.manager.renew(KEY, FIRST);
        assertThat(h.manager.inFlight()).isEqualTo(1);
        gate.countDown();
        Eventually.await("the renewal to finish", () -> h.manager.inFlight() == 0);
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }

    @Test
    void aRenewalGrantedForADroppedEntryIsUnsubscribed() {
        threaded();
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_2, 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(KEY, FIRST);
        Eventually.await("the renewal to reach the speaker", () -> h.seen("SUBSCRIBE").size() == 2);
        drop();
        gate.countDown();
        Eventually.await("the new SID to be unsubscribed", () -> h.unsubscribedSids().contains(SID_2));
        assertThat(h.unsubscribedSids()).containsExactly(SID_2);
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
    }

    @Test
    void aRenewalAnsweredAfterTheEntryWasSubscribedAgainIsStale() {
        threaded();
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_2, 1800)));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted("uuid:FAKE-SID-3", 1800));
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(KEY, FIRST);
        Eventually.await("the renewal to reach the speaker", () -> h.seen("SUBSCRIBE").size() == 2);
        drop();
        h.ensure();
        Eventually.await("the new subscription", () -> h.seen("SUBSCRIBE").size() == 3);
        gate.countDown();
        Eventually.await("the stale SID to be unsubscribed", () -> h.unsubscribedSids().contains(SID_2));
        Eventually.await("the calls to finish", () -> h.manager.inFlight() == 0);
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }
}
