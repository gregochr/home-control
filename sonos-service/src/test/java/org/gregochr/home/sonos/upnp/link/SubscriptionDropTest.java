package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PLAYER;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What happens to the SIDs of an entry that {@code sync} drops: unsubscribed while the player is still there at the
 * same address, and forgotten (never sent anywhere) once the speaker has left or moved.
 */
class SubscriptionDropTest {

    private static final String SID_1 = "uuid:FAKE-SID-1";
    private static final String SID_2 = "uuid:FAKE-SID-2";
    private static final LinkKey TOPOLOGY = new LinkKey(PLAYER, EventService.ZONE_GROUP_TOPOLOGY);
    private static final LinkKey RENDERING = new LinkKey(PLAYER, EventService.RENDERING_CONTROL);
    private static final String TOPOLOGY_PATH = GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY);

    private SubHarness h;

    @BeforeEach
    void start() {
        h = new SubHarness(TestTimings.normal(), false);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    private SubscriptionManager.Want here() {
        return new SubscriptionManager.Want(h.address(), 1);
    }

    @Test
    void anEntryNoLongerWantedWhileItsPlayerIsStillThereIsUnsubscribedOnceAtItsAddress() {
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(TOPOLOGY_PATH), granted(SID_2, 1800));
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), new Answer(200, "", Map.of()));
        h.manager.sync(Map.of(KEY, here(), TOPOLOGY, here()), Set.of(KEY, TOPOLOGY));
        assertThat(h.manager.activeCount()).isEqualTo(2);
        // The anchor moved: the player is still a player, but its anchored services are not wanted any more.
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        assertThat(h.seen("UNSUBSCRIBE")).hasSize(1);
        assertThat(h.seen("UNSUBSCRIBE").get(0).path()).isEqualTo(TOPOLOGY_PATH);
        assertThat(h.unsubscribedSids()).containsExactly(SID_2);
        assertThat(h.manager.activeCount()).isEqualTo(1);
        assertThat(h.manager.inFlight()).isZero();
    }

    @Test
    void anEntryNoLongerWantedWhoseOfflinePlayerIsStillThereGetsNoUnsubscribe() {
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(TOPOLOGY_PATH), granted(SID_2, 1800));
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), new Answer(200, "", Map.of()));
        h.manager.sync(Map.of(KEY, here(), TOPOLOGY, here()), Set.of(KEY, TOPOLOGY));
        assertThat(h.manager.activeCount()).isEqualTo(2);
        // The anchor moved because the old one went offline: it is not asked to unsubscribe.
        h.manager.sync(Map.of(KEY, here()), Set.of());
        assertThat(h.manager.activeCount()).isEqualTo(1);
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
        assertThat(h.manager.inFlight()).isZero();
    }

    @Test
    void anUnsubscribeQueuedByASyncIsStillSentWhenShutdownComesBeforeTheExecutorRunsIt() throws Exception {
        List<Runnable> held = new CopyOnWriteArrayList<>();
        AtomicBoolean holding = new AtomicBoolean();
        h.close();
        h = new SubHarness(TestTimings.normal(), task -> {
            if (holding.get()) {
                held.add(task);
            } else {
                task.run();
            }
        });
        h.speaker.always(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.always(FakeSpeaker.subscribe(TOPOLOGY_PATH), granted(SID_2, 1800));
        h.speaker.always(FakeSpeaker.unsubscribe(TOPOLOGY_PATH), new Answer(200, "", Map.of()));
        h.acceptUnsubscribe();
        h.manager.sync(Map.of(KEY, here(), TOPOLOGY, here()), Set.of(KEY, TOPOLOGY));
        assertThat(h.manager.activeCount()).isEqualTo(2);
        holding.set(true);
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        assertThat(held).hasSize(1);
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
        holding.set(false);
        // Shutdown closes the book before the executor has picked the unsubscribe up, and waits for it.
        CompletableFuture<Void> shutdown = CompletableFuture.runAsync(h.manager::closeAndUnsubscribe);
        Eventually.await("the manager to be closed", h.manager::closed);
        held.forEach(Runnable::run);
        shutdown.get(TestPatience.NETWORK.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(h.unsubscribedSids()).containsExactlyInAnyOrder(SID_1, SID_2);
        assertThat(h.manager.inFlight()).isZero();
    }

    @Test
    void anEntryWhosePlayerHasLeftTheHouseholdIsForgottenWithoutAnyRequest() {
        h.grant(SID_1, 1800);
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        LinkKey other = new LinkKey(FakeIds.player(2), EventService.AV_TRANSPORT);
        h.manager.sync(Map.of(other, here()), Set.of());
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
    }

    @Test
    void anEntryWhoseBootSequenceChangedIsForgottenWithoutAnyRequest() {
        h.grant(SID_1, 1800);
        h.manager.sync(Map.of(KEY, here()), Set.of(KEY));
        h.manager.sync(Map.of(KEY, new SubscriptionManager.Want(h.address(), 2)), Set.of());
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
    }

    @Test
    void aLapsingSidOfAnEntryNoLongerWantedIsUnsubscribedAtItsAddress() {
        lapseSid1();
        h.acceptUnsubscribe();
        h.manager.sync(Map.of(RENDERING, here()), Set.of(RENDERING));
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
        h.manager.sync(Map.of(RENDERING, here()), Set.of(RENDERING));
        assertThat(h.unsubscribedSids()).containsExactly(SID_1);
    }

    @Test
    void aLapsingSidIsNeverSentToTheAddressTheSpeakerHasLeftWhenItIsSubscribedAgainElsewhere() {
        lapseSid1();
        try (FakeSpeaker moved = FakeSpeaker.start()) {
            moved.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
            int before = h.speaker.requests().size();
            h.manager.ensure(KEY, moved.address(), 1);
            assertThat(h.manager.activeCount()).isEqualTo(1);
            assertThat(h.speaker.requests()).hasSize(before);
            assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
        }
    }

    @Test
    void aLapsingSidIsNeverSentToTheAddressTheSpeakerHasLeftWhenSyncMovesTheEntry() {
        lapseSid1();
        try (FakeSpeaker moved = FakeSpeaker.start()) {
            moved.always(FakeSpeaker.subscribe(PATH), granted(SID_2, 1800));
            int before = h.speaker.requests().size();
            SubscriptionManager.Want there = new SubscriptionManager.Want(moved.address(), 1);
            h.manager.sync(Map.of(KEY, there), Set.of(KEY));
            assertThat(h.manager.activeCount()).isEqualTo(1);
            assertThat(h.speaker.requests()).hasSize(before);
        }
    }

    /** A grant of SID 1 whose renewal is refused (403): the SID is kept as lapsing and the entry is absent. */
    private void lapseSid1() {
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID_1, 1800));
        h.speaker.once(FakeSpeaker.subscribe(PATH), new Answer(403, "", Map.of()));
        h.ensure();
        h.scheduler.advance(Duration.ofSeconds(1440));
        assertThat(h.manager.activeCount()).isZero();
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }
}
