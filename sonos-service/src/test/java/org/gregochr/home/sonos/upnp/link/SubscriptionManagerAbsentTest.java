package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PLAYER;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * An entry that is {@code Absent} under the generation a timer or a result was made for (its lease ran out and the
 * restart has not begun a new one, or its renewal was answered 412 and the restart is still to come) is left alone by
 * that timer or result, and a SUBSCRIBE that cannot reach the speaker leaves the entry absent, ready for the next
 * {@code ensure}.
 */
class SubscriptionManagerAbsentTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final String SID_3 = "uuid:FAKE-SID-3";
    private static final LinkKey TOPOLOGY = new LinkKey(PLAYER, EventService.ZONE_GROUP_TOPOLOGY);
    private static final String TOPOLOGY_PATH = GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY);
    private static final Answer EMPTY_200 = new Answer(200, "", Map.of());

    private SubHarness h;
    private CountDownLatch gate;

    private void direct() {
        h = new SubHarness(TestTimings.normal(), false);
    }

    private void threaded() {
        h = new SubHarness(TestTimings.normal(), true);
        gate = h.speaker.gate();
    }

    @AfterEach
    void stop() {
        if (gate != null) {
            gate.countDown();
        }
        h.close();
    }

    /** The key is active (SID 1), then its lease runs out and a sweep leaves it absent: the restart has no callback. */
    private void absentAtTheSameGeneration() {
        h.grant(SID_1, 1800);
        h.acceptUnsubscribe();
        h.ensure();
        assertThat(h.manager.activeCount()).isEqualTo(1);
        h.callbackBase = Optional.empty();
        h.clock.advance(Duration.ofSeconds(1801));
        h.manager.sweep();
        assertThat(h.manager.activeCount()).as("the sweep left the entry absent").isZero();
    }

    private SubscriptionManager.Want here() {
        return new SubscriptionManager.Want(h.address(), 1);
    }

    @Test
    void aSubscribeThatIsUnreachableLeavesTheEntryAbsentAndTheNextEnsureSubscribesAgain() {
        direct();
        h.speaker.close();

        h.ensure();

        assertThat(h.begun).hasValue(1);
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.manager.entryCount()).as("the failed entry is kept, absent").isEqualTo(1);
        assertThat(h.scheduler.pendingTasks()).as("no retry is set for an unreachable speaker").isZero();

        h.ensure();

        assertThat(h.begun).as("the absent entry was subscribed again").hasValue(2);
    }

    @Test
    void aRenewalResultForAnEntryThatIsAbsentAtTheSameGenerationIsStaleAndItsSidIsUnsubscribed() {
        threaded();
        h.speaker.once(FakeSpeaker.subscribe(TOPOLOGY_PATH), granted(SID_2, 1800));
        h.speaker.once(FakeSpeaker.subscribe(TOPOLOGY_PATH), new Held(gate, granted(SID_3, 1800)));
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), EMPTY_200);
        h.manager.sync(Map.of(TOPOLOGY, here()), Set.of(TOPOLOGY));
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(TOPOLOGY, 1);
        Eventually.await("the renewal to reach the speaker",
            () -> h.seen("SUBSCRIBE").stream().filter(r -> r.path().equals(TOPOLOGY_PATH)).count() == 2);
        h.callbackBase = Optional.empty();
        h.clock.advance(Duration.ofSeconds(1801));
        h.manager.sweep();

        gate.countDown();
        Eventually.await("every call to come back", () -> h.manager.inFlight() == 0);

        assertThat(h.manager.activeCount()).as("the late grant did not revive the entry").isZero();
        assertThat(h.unsubscribedSids()).as("the stale grant is released").contains(SID_3);
    }

    @Test
    void aCheckOfTheInitialWaitForAnEntryThatIsAbsentAtTheSameGenerationFlagsNothing() {
        direct();
        absentAtTheSameGeneration();

        h.manager.checkInitial(KEY, 1);

        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.fullReads).isEmpty();
        assertThat(h.silenceChanges).hasValue(0);
    }

    @Test
    void aRenewalTimerForAnEntryThatIsAbsentAtTheSameGenerationSendsNothing() {
        direct();
        absentAtTheSameGeneration();
        int subscribes = h.seen("SUBSCRIBE").size();

        h.manager.renew(KEY, 1);

        assertThat(h.seen("SUBSCRIBE")).hasSize(subscribes);
        assertThat(h.manager.activeCount()).isZero();
    }

    @Test
    void aRenewalTimerForAnEntryAbsentAfterA412BeforeItsRestartSendsNothing() {
        threaded();
        h.speaker.once(FakeSpeaker.subscribe(TOPOLOGY_PATH), granted(SID_2, 1800));
        h.speaker.once(FakeSpeaker.subscribe(TOPOLOGY_PATH), new Held(gate, new Answer(412, "", Map.of())));
        h.manager.sync(Map.of(TOPOLOGY, here()), Set.of(TOPOLOGY));
        Eventually.await("the grant", () -> h.manager.activeCount() == 1);
        h.manager.renew(TOPOLOGY, 1);
        Eventually.await("the renewal to reach the speaker",
            () -> h.seen("SUBSCRIBE").stream().filter(r -> r.path().equals(TOPOLOGY_PATH)).count() == 2);
        h.callbackBase = Optional.empty();
        gate.countDown();
        Eventually.await("the 412 to come back", () -> h.manager.inFlight() == 0);
        assertThat(h.manager.activeCount()).as("the 412 left the entry absent").isZero();
        int subscribes = h.seen("SUBSCRIBE").size();

        h.manager.renew(TOPOLOGY, 1);

        assertThat(h.seen("SUBSCRIBE")).hasSize(subscribes);
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.manager.entryCount()).isEqualTo(1);
    }

    @Test
    void anEnsureForAKeyWhoseCallbackIsOffSubscribesNothing() {
        direct();
        h.callbackBase = Optional.empty();
        h.speaker.always(FakeSpeaker.subscribe(PATH), EMPTY_200);

        h.ensure();

        assertThat(h.seen("SUBSCRIBE")).isEmpty();
    }
}
