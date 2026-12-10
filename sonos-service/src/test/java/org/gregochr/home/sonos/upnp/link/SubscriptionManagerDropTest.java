package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PLAYER;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An entry dropped (or shut down) while its renewal is in flight has its live SID unsubscribed once: the renewal's
 * own late grant of that same SID is not unsubscribed a second time (the speaker would answer 412). Any other SID the
 * late renewal grants is still unsubscribed.
 */
class SubscriptionManagerDropTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final String SID_3 = "uuid:FAKE-SID-3";
    private static final LinkKey TOPOLOGY = new LinkKey(PLAYER, EventService.ZONE_GROUP_TOPOLOGY);
    private static final String TOPOLOGY_PATH = GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY);
    private static final Answer EMPTY_200 = new Answer(200, "", Map.of());

    private SubHarness h;
    private CountDownLatch gate;

    @BeforeEach
    void start() {
        h = new SubHarness(TestTimings.normal(), true);
        gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), EMPTY_200);
        h.speaker.always(FakeSpeaker.unsubscribe(PATH), EMPTY_200);
    }

    @AfterEach
    void stop() {
        gate.countDown();
        h.close();
    }

    private SubscriptionManager.Want here() {
        return new SubscriptionManager.Want(h.address(), 1);
    }

    /** The topology entry is active with SID 2 and its renewal is held at the speaker; the gate answers it. */
    private void renewalInFlight(Answer renewalAnswer) {
        h.speaker.once(FakeSpeaker.subscribe(TOPOLOGY_PATH), granted(SID_2, 1800));
        h.speaker.once(FakeSpeaker.subscribe(TOPOLOGY_PATH), new Held(gate, renewalAnswer));
        h.manager.sync(Map.of(TOPOLOGY, here()), Set.of(TOPOLOGY));
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(TOPOLOGY, 1);
        Eventually.await("the renewal to reach the speaker",
            () -> h.seen("SUBSCRIBE").stream().filter(r -> r.path().equals(TOPOLOGY_PATH)).count() == 2);
    }

    private void awaitAllCallsDone() {
        Eventually.await("every call to come back", () -> h.manager.inFlight() == 0);
    }

    private long unsubscribesOf(String sid) {
        return h.unsubscribedSids().stream().filter(sid::equals).count();
    }

    @Test
    void aRenewingEntryDroppedWithReleaseIsUnsubscribedOnceAndItsLateGrantOfTheSameSidIsNotUnsubscribedAgain() {
        renewalInFlight(granted(SID_2, 1800));
        // The anchor moved: the player stays, the topology service is no longer wanted.
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        Eventually.await("the UNSUBSCRIBE of the live SID", () -> unsubscribesOf(SID_2) == 1);

        gate.countDown();
        awaitAllCallsDone();

        assertThat(unsubscribesOf(SID_2)).isEqualTo(1);
        assertThat(h.manager.lookup(h.token(0))).as("the dropped entry's token is gone").isEmpty();
    }

    @Test
    void aLateGrantOfAnotherSidIsStillUnsubscribed() {
        renewalInFlight(granted(SID_3, 1800));
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        Eventually.await("the UNSUBSCRIBE of the live SID", () -> unsubscribesOf(SID_2) == 1);

        gate.countDown();
        awaitAllCallsDone();

        assertThat(h.unsubscribedSids()).containsExactlyInAnyOrder(SID_2, SID_3);
    }

    @Test
    void aRenewalInFlightAtShutdownThatGrantsTheSameSidDoesNotUnsubscribeItASecondTime() {
        renewalInFlight(granted(SID_2, 1800));
        CompletableFuture<Void> closing = CompletableFuture.runAsync(h.manager::closeAndUnsubscribe);
        Eventually.await("the UNSUBSCRIBE of the live SID", () -> unsubscribesOf(SID_2) == 1);
        gate.countDown();
        closing.orTimeout(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).join();
        awaitAllCallsDone();

        assertThat(unsubscribesOf(SID_2)).isEqualTo(1);
    }

    @Test
    void aRenewingEntryDroppedWithoutReleaseStillHasItsLateGrantUnsubscribed() {
        renewalInFlight(granted(SID_2, 1800));
        // The player is offline: nothing is sent when the entry is dropped.
        h.manager.sync(Map.of(KEY, here()), Set.of());
        assertThat(h.unsubscribedSids()).isEmpty();

        gate.countDown();
        awaitAllCallsDone();

        assertThat(h.unsubscribedSids()).containsExactly(SID_2);
    }

    @Test
    void theNoteOfAReleasedSidIsForgottenWhenItsRenewalAnswersWithAFailure() {
        renewalInFlight(new Answer(500, "", Map.of()));
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        Eventually.await("the UNSUBSCRIBE of the live SID", () -> unsubscribesOf(SID_2) == 1);
        assertThat(h.manager.book().releasedCount()).isEqualTo(1);

        gate.countDown();
        awaitAllCallsDone();

        assertThat(h.manager.book().releasedCount()).isZero();
        assertThat(unsubscribesOf(SID_2)).isEqualTo(1);
    }

    @Test
    void aSidWhoseLeaseEndedBeforeTheDropIsNotNotedAsReleased() {
        renewalInFlight(granted(SID_2, 1800));
        h.clock.advance(Duration.ofSeconds(1801));
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        assertThat(h.unsubscribedSids()).isEmpty();
        assertThat(h.manager.book().releasedCount()).isZero();
        gate.countDown();
        awaitAllCallsDone();
        assertThat(h.unsubscribedSids()).containsExactly(SID_2);
    }
}
