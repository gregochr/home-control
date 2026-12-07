package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.sonos.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Timers that fire although their entry has gone, been replaced or been closed (a cancel that came too late). */
class SubscriptionManagerStaleTimerTest {

    private static final String SID = "uuid:FAKE-SID-1";

    private SubHarness h;

    @BeforeEach
    void start() {
        h = new SubHarness(TestTimings.normal(), true, true);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    private void awaitSubscribes(int count) {
        Eventually.await(count + " SUBSCRIBEs", () -> h.seen("SUBSCRIBE").size() >= count);
    }

    private void drop() {
        h.manager.sync(Map.of(), Set.of());
    }

    @Test
    void aRetryForADroppedEntryDoesNothing() {
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.ensure();
        awaitSubscribes(1);
        Eventually.await("the retry to be armed", () -> h.manager.inFlight() == 0);
        drop();
        h.scheduler.advance(Duration.ofSeconds(2));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aRetryForAnOlderGenerationDoesNothing() {
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.ensure();
        awaitSubscribes(1);
        Eventually.await("the retry to be armed", () -> h.manager.inFlight() == 0);
        drop();
        h.ensure();
        awaitSubscribes(2);
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.scheduler.advance(Duration.ofSeconds(2));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }

    @Test
    void anInitialEventCheckForADroppedEntryFlagsNothing() {
        h.grant(SID, 1800);
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        drop();
        h.scheduler.advance(Duration.ofSeconds(11));
        assertThat(h.fullReads).isEmpty();
        assertThat(h.silenceChanges.get()).isZero();
    }

    @Test
    void anInitialEventCheckAfterShutdownFlagsNothing() {
        h.grant(SID, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.closeAndUnsubscribe();
        h.scheduler.advance(Duration.ofSeconds(11));
        assertThat(h.fullReads).isEmpty();
    }

    @Test
    void aRenewalTimerForADroppedEntryDoesNothing() {
        h.grant(SID, 1800);
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        drop();
        h.scheduler.advance(Duration.ofSeconds(1500));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aRenewalTimerThatFiresWhileTheRenewalIsAlreadyRunningDoesNothing() {
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID, 1800)));
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.scheduler.advance(Duration.ofSeconds(1440));
        awaitSubscribes(2);
        h.scheduler.advance(Duration.ofSeconds(1500));
        gate.countDown();
        Eventually.await("the renewal to finish", () -> h.manager.inFlight() == 0);
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }

    @Test
    void aRenewalGrantedForADroppedEntryIsUnsubscribed() {
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted("uuid:FAKE-SID-2", 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.scheduler.advance(Duration.ofSeconds(1440));
        awaitSubscribes(2);
        drop();
        gate.countDown();
        Eventually.await("the new SID to be unsubscribed", () -> h.unsubscribedSids().contains("uuid:FAKE-SID-2"));
    }

    @Test
    void aRenewalAnsweredAfterTheEntryWasSubscribedAgainIsStale() {
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted("uuid:FAKE-SID-2", 1800)));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted("uuid:FAKE-SID-3", 1800));
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.scheduler.advance(Duration.ofSeconds(1440));
        awaitSubscribes(2);
        drop();
        h.ensure();
        awaitSubscribes(3);
        gate.countDown();
        Eventually.await("the stale SID to be unsubscribed", () -> h.unsubscribedSids().contains("uuid:FAKE-SID-2"));
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void aRetryAfterShutdownDoesNothing() {
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.ensure();
        awaitSubscribes(1);
        Eventually.await("the retry to be armed", () -> h.manager.inFlight() == 0);
        h.manager.closeAndUnsubscribe();
        h.scheduler.advance(Duration.ofSeconds(2));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aRenewalTimerAfterShutdownDoesNothing() {
        h.grant(SID, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.closeAndUnsubscribe();
        h.scheduler.advance(Duration.ofSeconds(1500));
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }
}
