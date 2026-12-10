package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PLAYER;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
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
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * An entry dropped (or shut down) while its renewal is in flight has its live SID unsubscribed, and the renewal's late
 * grant of the same SID is unsubscribed again, deliberately: the second UNSUBSCRIBE is the safety net for the first
 * failing, and when the first worked the speaker's 412 is expected, leaves nothing behind and is not a warning.
 */
class SubscriptionManagerDropTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final String SID_3 = "uuid:FAKE-SID-3";
    private static final LinkKey TOPOLOGY = new LinkKey(PLAYER, EventService.ZONE_GROUP_TOPOLOGY);
    private static final String TOPOLOGY_PATH = GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY);
    private static final Answer EMPTY_200 = new Answer(200, "", Map.of());
    private static final Answer PRECONDITION_FAILED = new Answer(412, "", Map.of());
    private static final Answer SERVER_ERROR = new Answer(500, "", Map.of());

    private SubHarness h;
    private CountDownLatch gate;

    @BeforeEach
    void start() {
        h = new SubHarness(TestTimings.normal(), true);
        gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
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

    private void dropWithRelease() {
        // The anchor moved: the player stays, the topology service is no longer wanted.
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
    }

    private void awaitAllCallsDone() {
        Eventually.await("every call to come back", () -> h.manager.inFlight() == 0);
    }

    private long unsubscribesOf(String sid) {
        return h.unsubscribedSids().stream().filter(sid::equals).count();
    }

    @Test
    void aRenewingEntryDroppedWithReleaseHasItsLateGrantOfTheSameSidUnsubscribedAgain() {
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), EMPTY_200);
        renewalInFlight(granted(SID_2, 1800));
        dropWithRelease();
        Eventually.await("the UNSUBSCRIBE of the live SID", () -> unsubscribesOf(SID_2) == 1);

        gate.countDown();
        awaitAllCallsDone();

        assertThat(unsubscribesOf(SID_2)).as("the second UNSUBSCRIBE is the safety net").isEqualTo(2);
    }

    @Test
    void aSpeakerThatAnswers412ToTheSecondUnsubscribeLeavesNothingBehindAndLogsNoWarning() {
        h.speaker.once(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), EMPTY_200);
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), PRECONDITION_FAILED);
        renewalInFlight(granted(SID_2, 1800));
        dropWithRelease();
        Eventually.await("the UNSUBSCRIBE of the live SID", () -> unsubscribesOf(SID_2) == 1);

        try (LogCapture log = new LogCapture()) {
            gate.countDown();
            awaitAllCallsDone();

            assertThat(unsubscribesOf(SID_2)).isEqualTo(2);
            assertThat(log.events()).extracting(ILoggingEvent::getLevel)
                .as("a 412 to an UNSUBSCRIBE is expected").noneMatch(level -> level.isGreaterOrEqual(Level.WARN));
            assertThat(log.messages()).contains("An UNSUBSCRIBE found its SID already gone");
        }
        assertThat(h.manager.lookup(h.token(0))).as("the dropped entry's token is gone").isEmpty();
        assertThat(h.manager.entryCount()).as("only the wanted entry is left").isEqualTo(1);
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void whenTheFirstUnsubscribeFailsTheSecondStillReleasesTheSid() {
        h.speaker.once(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), SERVER_ERROR);
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), EMPTY_200);
        renewalInFlight(granted(SID_2, 1800));
        try (LogCapture log = new LogCapture()) {
            dropWithRelease();
            Eventually.await("the failed UNSUBSCRIBE", () -> unsubscribesOf(SID_2) == 1);

            gate.countDown();
            awaitAllCallsDone();

            assertThat(h.seen("UNSUBSCRIBE").stream().filter(r -> SID_2.equals(r.headers().get("sid"))).count())
                .as("the late grant was unsubscribed, and that one was answered 200").isEqualTo(2);
            assertThat(log.messages()).as("a 500 is not the expected 412")
                .doesNotContain("An UNSUBSCRIBE found its SID already gone");
        }
    }

    @Test
    void aLateGrantOfAnotherSidIsUnsubscribedToo() {
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), EMPTY_200);
        renewalInFlight(granted(SID_3, 1800));
        dropWithRelease();
        Eventually.await("the UNSUBSCRIBE of the live SID", () -> unsubscribesOf(SID_2) == 1);

        gate.countDown();
        awaitAllCallsDone();

        assertThat(h.unsubscribedSids()).containsExactlyInAnyOrder(SID_2, SID_3);
    }

    @Test
    void aRenewalInFlightAtShutdownThatGrantsTheSameSidHasItUnsubscribedAgain() {
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), EMPTY_200);
        renewalInFlight(granted(SID_2, 1800));
        CompletableFuture<Void> closing = CompletableFuture.runAsync(h.manager::closeAndUnsubscribe);
        Eventually.await("the UNSUBSCRIBE of the live SID", () -> unsubscribesOf(SID_2) == 1);
        gate.countDown();
        closing.orTimeout(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).join();
        awaitAllCallsDone();

        assertThat(unsubscribesOf(SID_2)).isEqualTo(2);
    }

    @Test
    void aRenewingEntryDroppedWithoutReleaseSendsNothingUntilItsLateGrantIsUnsubscribed() {
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), EMPTY_200);
        renewalInFlight(granted(SID_2, 1800));
        // The player is offline: nothing is sent when the entry is dropped.
        h.manager.sync(Map.of(KEY, here()), Set.of());
        assertThat(h.unsubscribedSids()).isEmpty();

        gate.countDown();
        awaitAllCallsDone();

        assertThat(h.unsubscribedSids()).containsExactly(SID_2);
    }
}
