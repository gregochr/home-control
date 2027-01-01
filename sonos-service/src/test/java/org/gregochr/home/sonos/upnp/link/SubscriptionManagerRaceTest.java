package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.event;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The races of the state table, with SUBSCRIBEs, renewals and UNSUBSCRIBEs held at the fake speaker. */
class SubscriptionManagerRaceTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final Answer EMPTY_200 = new Answer(200, "", Map.of());

    private SubHarness h;

    private void start(Duration shutdownBudget) {
        h = new SubHarness(TestTimings.of(TestPatience.SOCKET, shutdownBudget, Duration.ofSeconds(1),
            Duration.ofMinutes(5)), true);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    private void awaitSubscribes(int count) {
        Eventually.await(count + " SUBSCRIBEs", () -> h.seen("SUBSCRIBE").size() >= count);
    }

    @Test
    void anEventThatArrivesBeforeTheSubscribeAnswersIsHeldAndAppliedWhenTheSidMatches() {
        start(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.ensure();
        awaitSubscribes(1);
        String token = h.token(0);
        assertThat(h.manager.lookup(token).orElseThrow().subscribing()).isTrue();
        h.manager.deliver(token, event(SID_1, 0));
        assertThat(h.sink().applied).isEmpty();
        gate.countDown();
        Eventually.await("the held event to be applied", () -> h.sink().applied.size() == 1);
        assertThat(h.sink().gaps.get()).isZero();
        assertThat(h.manager.lookup(token).orElseThrow().sid()).isEqualTo(SID_1);
    }

    @Test
    void anEventWithAnotherSidThanTheOneGrantedIsDiscardedWithNoGap() {
        start(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.ensure();
        awaitSubscribes(1);
        h.manager.deliver(h.token(0), event(SID_2, 7));
        h.manager.deliver(h.token(0), event(SID_1, 0));
        gate.countDown();
        Eventually.await("the granted SID's event to be applied", () -> h.sink().applied.size() == 1);
        assertThat(h.sink().applied).containsExactly(0L);
        assertThat(h.sink().gaps.get()).isZero();
    }

    @Test
    void eventsHeldForASubscribeThatFailsAreDiscardedAsAGap() {
        start(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, new Answer(500, "", Map.of())));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, "", Map.of()));
        h.ensure();
        awaitSubscribes(1);
        h.manager.deliver(h.token(0), event(SID_1, 0));
        gate.countDown();
        Eventually.await("the gap", () -> h.sink().gaps.get() == 1);
        assertThat(h.sink().applied).isEmpty();
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
    }

    @Test
    void aSidGrantedToAnEntryThatWasDroppedMeanwhileIsUnsubscribed() {
        start(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        awaitSubscribes(1);
        h.manager.sync(Map.of(), Set.of());
        gate.countDown();
        Eventually.await("the UNSUBSCRIBE", () -> h.unsubscribedSids().contains(SID_1));
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
    }

    @Test
    void aSidGrantedForAnOlderGenerationIsUnsubscribedAndTheNewOneIsKept() {
        start(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
        h.acceptUnsubscribe();
        h.ensure();
        awaitSubscribes(1);
        h.manager.ensure(KEY, h.address(), 2);
        awaitSubscribes(2);
        Eventually.await("the second grant", () -> h.manager.activeCount() == 1);
        gate.countDown();
        Eventually.await("the old SID to be unsubscribed", () -> h.unsubscribedSids().contains(SID_1));
        assertThat(h.manager.lookup(h.token(1)).orElseThrow().sid()).isEqualTo(SID_2);
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void aTokenIsFindableWhileARenewalIsInFlightWithItsSid() {
        start(Duration.ofSeconds(2));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        String token = h.token(0);
        h.manager.renew(KEY, 1);
        awaitSubscribes(2);
        assertThat(h.manager.lookup(token).orElseThrow().sid()).isEqualTo(SID_1);
        assertThat(h.manager.activeCount()).isEqualTo(1);
        h.manager.deliver(token, event(SID_1, 0));
        Eventually.await("the event", () -> h.sink().applied.size() == 1);
        gate.countDown();
        Eventually.await("the renewal to finish", () -> h.manager.inFlight() == 0);
    }

    @Test
    void shuttingDownUnsubscribesEveryActiveSidInParallelAndIgnoresLaterCalls() {
        start(Duration.ofSeconds(2));
        h.grant(SID_1, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.closeAndUnsubscribe();
        assertThat(h.manager.closed()).isTrue();
        Eventually.await("the UNSUBSCRIBE", () -> h.unsubscribedSids().equals(List.of(SID_1)));
        h.manager.closeAndUnsubscribe();
        h.ensure();
        h.manager.sync(Map.of(KEY, new SubscriptionManager.Want(h.address(), 1)), Set.of(KEY));
        Eventually.await("the calls to finish", () -> h.manager.inFlight() == 0);
        assertThat(h.seen("UNSUBSCRIBE")).hasSize(1);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        assertThat(h.manager.lookup(h.token(0))).isEmpty();
    }

    @Test
    void anUnsubscribeThatNeverAnswersDoesNotKeepShutdownFromReturning() {
        start(Duration.ofMillis(300));
        h.grant(SID_1, 1800);
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.speaker.always(FakeSpeaker.unsubscribe(PATH), new Held(h.speaker.gate(), EMPTY_200));
        h.manager.closeAndUnsubscribe();
        assertThat(h.manager.closed()).isTrue();
        Eventually.await("the UNSUBSCRIBE to arrive", () -> h.seen("UNSUBSCRIBE").size() == 1);
    }

    @Test
    void whenOneUnsubscribeNeverAnswersTheOtherSidStillGetsItsOwn() {
        start(Duration.ofMillis(300));
        LinkKey renderingKey = new LinkKey(SubHarness.PLAYER, EventService.RENDERING_CONTROL);
        String renderingPath = GenaClient.path(EventService.RENDERING_CONTROL);
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(renderingPath), granted(SID_2, 1800));
        h.speaker.always(FakeSpeaker.unsubscribe(PATH), new Held(h.speaker.gate(), EMPTY_200));
        h.speaker.always(FakeSpeaker.unsubscribe(renderingPath), EMPTY_200);
        h.ensure();
        h.manager.ensure(renderingKey, h.address(), 1);
        Eventually.await("both grants", () -> h.manager.activeCount() == 2);
        h.manager.closeAndUnsubscribe();
        Eventually.await("the other SID to be unsubscribed", () -> h.unsubscribedSids().contains(SID_2));
        assertThat(h.unsubscribedSids()).contains(SID_2);
    }

    @Test
    void aRenewalInFlightAtShutdownHasItsSidUnsubscribedWhenItAnswersInsideTheBudget() {
        start(Duration.ofSeconds(5));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_2, 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(KEY, 1);
        awaitSubscribes(2);
        CompletableFuture<Void> closing = CompletableFuture.runAsync(h.manager::closeAndUnsubscribe);
        Eventually.await("shutdown to start", () -> h.manager.closed());
        gate.countDown();
        closing.orTimeout(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).join();
        Eventually.await("both SIDs to be unsubscribed", () -> h.unsubscribedSids().containsAll(List.of(SID_1, SID_2)));
        assertThat(h.unsubscribedSids()).contains(SID_1, SID_2);
        assertThat(h.manager.activeCount()).isZero();
    }

    @Test
    void aSubscribeInFlightAtShutdownHasItsSidUnsubscribedWhenItAnswersInsideTheBudget() {
        start(Duration.ofSeconds(5));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        awaitSubscribes(1);
        CompletableFuture<Void> closing = CompletableFuture.runAsync(h.manager::closeAndUnsubscribe);
        Eventually.await("shutdown to start", () -> h.manager.closed());
        gate.countDown();
        closing.orTimeout(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).join();
        Eventually.await("the SID to be unsubscribed", () -> h.unsubscribedSids().equals(List.of(SID_1)));
        assertThat(h.manager.activeCount()).isZero();
    }

    @Test
    void aSubscribeThatAnswersAfterTheBudgetIsLeftToExpire() {
        start(Duration.ofMillis(300));
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Held(gate, granted(SID_1, 1800)));
        h.acceptUnsubscribe();
        h.ensure();
        awaitSubscribes(1);
        h.manager.closeAndUnsubscribe();
        h.clock.advance(Duration.ofSeconds(10));
        gate.countDown();
        Eventually.await("the late answer to be handled", () -> h.manager.inFlight() == 0);
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
        assertThat(h.manager.activeCount()).isZero();
    }
}
