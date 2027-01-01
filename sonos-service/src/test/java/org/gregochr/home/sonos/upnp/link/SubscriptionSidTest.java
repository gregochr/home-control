package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.event;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * How a subscription treats the SID of each NOTIFY, what a renewal in flight does with a NOTIFY of another SID, and
 * the guards on calls that are queued or rejected.
 */
class SubscriptionSidTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final long FIRST = 1;
    private static final Answer FAILED = new Answer(500, "", Map.of());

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

    /** A grant of SID 1, then a renewal held at the speaker, which will grant {@code then} once released. */
    private CountDownLatch renewalHeld(Answer then) {
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, then));
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(KEY, FIRST);
        Eventually.await("the renewal to reach the speaker", () -> h.seen("SUBSCRIBE").size() == 2);
        return gate;
    }

    private void renewalDone() {
        Eventually.await("the renewal to finish", () -> h.manager.inFlight() == 0);
    }

    @Test
    void anActiveSubscriptionDropsAnEventOfAnotherSidAndDoesNotCountItAsHeardFrom() {
        direct();
        h.grant(SID_1, 1800);
        h.ensure();
        String token = h.token(0);
        h.manager.deliver(token, event(SID_2, 0));
        assertThat(h.sink().applied).isEmpty();
        assertThat(h.sink().gaps.get()).isZero();
        h.manager.checkInitial(KEY, FIRST);
        assertThat(h.manager.anySilent()).isTrue();
        h.manager.deliver(token, event(SID_1, 0));
        assertThat(h.sink().applied).containsExactly(0L);
        assertThat(h.manager.anySilent()).isFalse();
    }

    @Test
    void aTokenIsPendingWhileASubscribeOrARenewalIsInFlightAndNotWhenActive() {
        threaded();
        CountDownLatch gate = renewalHeld(granted(SID_2, 1800));
        TokenInfo renewing = h.manager.lookup(h.token(0)).orElseThrow();
        assertThat(renewing.pending()).isTrue();
        assertThat(renewing.sid()).isEqualTo(SID_1);
        gate.countDown();
        renewalDone();
        assertThat(h.manager.lookup(h.token(0)).orElseThrow().pending()).isFalse();
    }

    @Test
    void aNotifyOfTheNewSidBeforeTheRenewalAnswersIsHeldAndAppliedOnceTheRenewalAdoptsIt() {
        threaded();
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_2, 1800)));
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        String token = h.token(0);
        // No event has come yet, so the first subscription is flagged silent (and read in full).
        h.manager.checkInitial(KEY, FIRST);
        assertThat(h.manager.anySilent()).isTrue();
        h.manager.renew(KEY, FIRST);
        Eventually.await("the renewal to reach the speaker", () -> h.seen("SUBSCRIBE").size() == 2);
        h.manager.deliver(token, event(SID_2, 0));
        assertThat(h.sink().applied).isEmpty();
        assertThat(h.manager.anySilent()).isTrue();
        gate.countDown();
        renewalDone();
        Eventually.await("the held event", () -> h.sink().applied.size() == 1);
        assertThat(h.fullReads).containsExactly(KEY, KEY);
        assertThat(h.manager.anySilent()).isFalse();
        h.manager.checkInitial(KEY, FIRST);
        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.fullReads).containsExactly(KEY, KEY);
    }

    @Test
    void aRenewalThatAdoptsAnSidWhoseEventWasHeldEndsTheSilenceOfASubscriptionThatHadNoEvent() {
        threaded();
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_2, 1800)));
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.checkInitial(KEY, FIRST);
        assertThat(h.manager.anySilent()).isTrue();
        int changes = h.silenceChanges.get();
        h.manager.renew(KEY, FIRST);
        Eventually.await("the renewal to reach the speaker", () -> h.seen("SUBSCRIBE").size() == 2);
        h.manager.deliver(h.token(0), event(SID_2, 0));
        assertThat(h.manager.anySilent()).isTrue();
        gate.countDown();
        renewalDone();
        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.silenceChanges.get()).isEqualTo(changes + 1);
        Eventually.await("the held event", () -> h.sink().applied.size() == 1);
    }

    @Test
    void aRenewalThatAdoptsAHeldEventLogsTheEndOfTheSilenceOnceAndTheLaterEventsLogNothing() {
        threaded();
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_2, 1800)));
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        try (LogCapture log = new LogCapture()) {
            h.manager.checkInitial(KEY, FIRST);
            h.manager.renew(KEY, FIRST);
            Eventually.await("the renewal to reach the speaker", () -> h.seen("SUBSCRIBE").size() == 2);
            h.manager.deliver(h.token(0), event(SID_2, 0));
            gate.countDown();
            renewalDone();
            h.manager.deliver(h.token(0), event(SID_2, 1));

            assertThat(log.messages()).filteredOn(message -> message.startsWith("A subscription is no longer silent"))
                .hasSize(1);
            assertThat(log.messages()).filteredOn(message -> message.startsWith("A subscription has delivered no"))
                .hasSize(1);
        }
    }

    @Test
    void aNotifyOfTheNewSidThatArrivesRightAfterTheRenewalMadeItActiveIsAppliedNotCleared() {
        direct();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.ensure();
        String token = h.token(0);
        h.health.hardFailure(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        // The renewal's own result tells health the player is reachable again: that is the first thing done once
        // the new SID is active, so the NOTIFY arrives where it would arrive in the middle of the hand-over.
        h.onHealthChange = () -> h.manager.deliver(token, event(SID_2, 0));
        h.scheduler.advance(Duration.ofSeconds(1440));
        assertThat(h.manager.lookup(token).orElseThrow().sid()).isEqualTo(SID_2);
        assertThat(h.sink().applied).containsExactly(0L);
        assertThat(h.sink().gaps.get()).isZero();
        assertThat(h.manager.anySilent()).isFalse();
    }

    @Test
    void aNotifyOfTheNewSidAfterTheRenewalAnsweredIsAppliedAndOneOfTheOldSidIsDropped() {
        threaded();
        CountDownLatch gate = renewalHeld(granted(SID_2, 1800));
        String token = h.token(0);
        gate.countDown();
        renewalDone();
        h.manager.deliver(token, event(SID_1, 57));
        h.manager.deliver(token, event(SID_2, 0));
        Eventually.await("the event of the new SID", () -> h.sink().applied.size() == 1);
        assertThat(h.sink().applied).containsExactly(0L);
        assertThat(h.sink().gaps.get()).isZero();
    }

    @Test
    void aRenewalThatGrantsNoEventsOfItsNewSidArmsTheInitialEventCheck() {
        threaded();
        CountDownLatch gate = renewalHeld(granted(SID_2, 1800));
        h.manager.deliver(h.token(0), event(SID_1, 0));
        Eventually.await("the event of the old SID", () -> h.sink().applied.size() == 1);
        gate.countDown();
        renewalDone();
        assertThat(h.manager.anySilent()).isFalse();
        // The check armed by the first grant sees the old SID's event; the one armed by the renewal sees none.
        h.scheduler.advance(Duration.ofSeconds(10));
        Eventually.await("the new SID to be flagged silent", h.manager::anySilent);
    }

    @Test
    void aNotifyHeldForAnotherSidIsDiscardedWhenTheRenewalKeepsTheSid() {
        threaded();
        CountDownLatch gate = renewalHeld(granted(SID_1, 1800));
        h.manager.deliver(h.token(0), event(SID_2, 0));
        gate.countDown();
        renewalDone();
        h.manager.deliver(h.token(0), event(SID_1, 0));
        Eventually.await("the event of the kept SID", () -> h.sink().applied.size() == 1);
        assertThat(h.sink().applied).containsExactly(0L);
        assertThat(h.fullReads).isEmpty();
    }

    @Test
    void aNotifyHeldForAnotherSidIsDiscardedWhenTheRenewalFails() {
        threaded();
        CountDownLatch gate = renewalHeld(FAILED);
        h.manager.deliver(h.token(0), event(SID_2, 0));
        gate.countDown();
        renewalDone();
        assertThat(h.sink().applied).isEmpty();
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
    }

    @Test
    void aFailedSubscribesBackoffIsNotBypassedByAnEnsureForTheSameAddressAndBootSequence() {
        direct();
        h.speaker.always(FakeSpeaker.subscribe(PATH), FAILED);
        h.ensure();
        for (int i = 0; i < 20; i++) {
            h.ensure();
        }
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        h.scheduler.advance(Duration.ofMillis(999));
        h.ensure();
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }

    @Test
    void aChangedBootSequenceSubscribesAtOnceEvenDuringABackoff() {
        direct();
        h.speaker.always(FakeSpeaker.subscribe(PATH), FAILED);
        h.ensure();
        h.manager.ensure(KEY, h.address(), 2);
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }

    @Test
    void aBurstOfTopologyChangesWhileTheSubscribesAreHeldSendsOneSubscribePerService() {
        threaded();
        CountDownLatch gate = h.speaker.gate();
        for (EventService service : EventService.values()) {
            h.speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), new Held(gate, granted(SID_1, 1800)));
        }
        TopologyCache cache = new TopologyCache(topology -> { });
        List<LinkKey> reads = new ArrayList<>();
        LinkReactions reactions = new LinkReactions(h.health, cache, new Anchors(), h.manager,
            reads::add, player -> { },
            new HouseholdReads(new Sources(new ListenerHub(Runnable::run), cache), key -> false, key -> { }),
            h.clock.ticker(), h.scheduler, Runnable::run);
        Topology topology = Topologies.of(1, Map.of(1, h.address().getPort()), 1);
        cache.offer(topology);
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        for (int i = 0; i < 20; i++) {
            reactions.topologyChanged(topology);
        }
        Eventually.await("every service to reach the speaker", () -> h.seen("SUBSCRIBE").size() == 4);
        for (int i = 0; i < 20; i++) {
            reactions.topologyChanged(topology);
        }
        gate.countDown();
        Eventually.await("the calls to finish", () -> h.manager.inFlight() == 0);
        assertThat(h.seen("SUBSCRIBE")).extracting(FakeSpeaker.Recorded::path).doesNotHaveDuplicates().hasSize(4);
    }

    @Test
    void aCallTheExecutorRejectsIsLetGoAndSendsNothing() {
        h = new SubHarness(TestTimings.normal(), task -> {
            throw new RejectedExecutionException("shut down");
        });
        try (LogCapture log = new LogCapture()) {
            h.ensure();
            assertThat(log.messages()).contains("A subscription call was rejected by the executor");
        }
        assertThat(h.manager.inFlight()).isZero();
        assertThat(h.seen("SUBSCRIBE")).isEmpty();
    }

    @Test
    void aCallQueuedBeforeShutdownDoesNothingWhenItRunsAfterIt() {
        List<Runnable> queued = new ArrayList<>();
        h = new SubHarness(TestTimings.of(Duration.ofSeconds(5), Duration.ofMillis(50), Duration.ofSeconds(1),
            Duration.ofMinutes(5)), queued::add);
        h.grant(SID_1, 1800);
        h.ensure();
        h.manager.closeAndUnsubscribe();
        queued.forEach(Runnable::run);
        assertThat(h.seen("SUBSCRIBE")).isEmpty();
        assertThat(h.manager.inFlight()).isZero();
    }
}
