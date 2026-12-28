package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RecoveryTest {

    private LinkRig rig;
    private ManualScheduler scheduler;
    private final List<LinkKey> requested = new CopyOnWriteArrayList<>();
    private Consumer<LinkKey> request = requested::add;
    private Recovery recovery;

    @BeforeEach
    void start() {
        rig = new LinkRig(true, 1, 2);
        scheduler = new ManualScheduler(rig.clock);
        recovery = new Recovery(rig.transport, rig.cache, rig.health, new Anchors(), rig.told,
            key -> request.accept(key), Runnable::run, scheduler, rig.clocks, TestTimings.normal());
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private LinkKey key(int player, EventService service) {
        return new LinkKey(rig.player(player), service);
    }

    /** Tells the listeners a state, a volume and that the player is muted, which is what the rig's speakers answer. */
    private void told(int player, TransportState state, Integer volume) {
        told(player, state, volume, true);
    }

    private void told(int player, TransportState state, Integer volume, Boolean muted) {
        rig.told.update(rig.player(player), new PlayerReport(state, null, null, null, null, null,
            org.gregochr.home.sonos.device.TrackState.ABSENT, volume, muted, null));
    }

    @Test
    void probingWithNoTopologyDoesNothing() {
        TopologyCache empty = new TopologyCache(topology -> { });
        new Recovery(rig.transport, empty, rig.health, new Anchors(), rig.told, requested::add, Runnable::run,
            scheduler, rig.clocks, TestTimings.normal()).probe();
        assertThat(rig.count("GetTransportInfo")).isZero();
    }

    @Test
    void theProbeAsksEveryPlayerForItsTransportStateVolumeAndMuteAndFeedsHealth() {
        recovery.probe();
        assertThat(rig.count("GetTransportInfo")).isEqualTo(2);
        assertThat(rig.count("GetVolume")).isEqualTo(2);
        assertThat(rig.count("GetMute")).isEqualTo(2);
        assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        assertThat(rig.transport.status(rig.player(2)).online()).isTrue();
    }

    @Test
    void aTransportStateThatDiffersForACoordinatorAndEveryDifferingVolumeOrMuteRequestAFullRead() {
        recovery.probe();
        assertThat(requested).containsExactlyInAnyOrder(key(1, EventService.AV_TRANSPORT),
            key(1, EventService.RENDERING_CONTROL), key(2, EventService.RENDERING_CONTROL));
    }

    @Test
    void aMembersTransportStateIsNotCompared() {
        told(1, TransportState.PLAYING, 25);
        told(2, null, 25);
        recovery.probe();
        assertThat(requested).isEmpty();
    }

    @Test
    void whenWhatWasToldMatchesNothingIsRequested() {
        told(1, TransportState.PLAYING, 25);
        told(2, TransportState.STOPPED, 25);
        recovery.probe();
        assertThat(requested).isEmpty();
    }

    @Test
    void aCoordinatorWhoseTransportCallFailsIsNeverTakenForOneWhoseStateDiffers() {
        told(1, TransportState.PLAYING, 25);
        told(2, TransportState.STOPPED, 25);
        rig.speaker(1).fail("GetTransportInfo", 500, "");
        rig.speaker(2).fail("GetTransportInfo", 500, "");
        recovery.probe();
        assertThat(requested).doesNotContain(key(1, EventService.AV_TRANSPORT), key(2, EventService.AV_TRANSPORT));
    }

    @Test
    void aDifferingVolumeAloneRequestsOnlyRenderingControl() {
        told(1, TransportState.PLAYING, 25);
        told(2, null, 10);
        recovery.probe();
        assertThat(requested).containsExactly(key(2, EventService.RENDERING_CONTROL));
    }

    @Test
    void aDifferingMuteAloneRequestsOnlyRenderingControl() {
        told(1, TransportState.PLAYING, 25, true);
        told(2, TransportState.STOPPED, 25, false);
        recovery.probe();
        assertThat(requested).containsExactly(key(2, EventService.RENDERING_CONTROL));
    }

    @Test
    void aMuteThatTheListenersWereNeverToldRequestsRenderingControl() {
        told(1, TransportState.PLAYING, 25, null);
        told(2, TransportState.STOPPED, 25, true);
        recovery.probe();
        assertThat(requested).containsExactly(key(1, EventService.RENDERING_CONTROL));
    }

    @Test
    void aMuteThatCouldNotBeReadRequestsNothingForIt() {
        rig.speaker(1).fail("GetMute", 500, "");
        rig.speaker(2).fail("GetMute", 500, "");
        told(1, TransportState.PLAYING, 25, null);
        told(2, TransportState.STOPPED, 25, null);
        recovery.probe();
        assertThat(requested).isEmpty();
    }

    @Test
    void aDifferingCoordinatorStateAloneRequestsOnlyAvTransport() {
        told(1, TransportState.PAUSED, 25);
        told(2, null, 25);
        recovery.probe();
        assertThat(requested).containsExactly(key(1, EventService.AV_TRANSPORT));
    }

    @Test
    void aProbeThatFailsRequestsNothing() {
        for (int player = 1; player <= 2; player++) {
            rig.speaker(player).fail("GetTransportInfo", 500, "");
            rig.speaker(player).fail("GetVolume", 500, "");
            rig.speaker(player).fail("GetMute", 500, "");
        }
        recovery.probe();
        assertThat(requested).isEmpty();
    }

    @Test
    void aProbeStartedWhileOneIsRunningDoesNothing() {
        List<LinkKey> seen = new ArrayList<>();
        request = key -> {
            seen.add(key);
            if (seen.size() == 1) {
                int before = rig.count("GetTransportInfo");
                recovery.probe();
                assertThat(rig.count("GetTransportInfo")).isEqualTo(before);
            }
        };
        recovery.probe();
        assertThat(seen).isNotEmpty();
        recovery.probe();
        assertThat(rig.count("GetTransportInfo")).isEqualTo(4);
    }

    @Test
    void reconciliationReadsTheTopologyEveryCoordinatorAndEveryPlayerSpreadOverThePeriod() {
        rig.health.reachable(rig.player(1), rig.health.mark(rig.player(1)));
        rig.health.reachable(rig.player(2), rig.health.mark(rig.player(2)));
        // Past the quick checks of two players that have just come online, which compare and ask for reads too.
        scheduler.advance(SpeakerChecks.QUICK_WINDOW.plus(SpeakerChecks.QUICK_PERIOD));
        requested.clear();
        recovery.reconcile();
        scheduler.advance(Duration.ZERO);
        assertThat(requested).hasSize(1).first().extracting(LinkKey::service).isEqualTo(
            EventService.ZONE_GROUP_TOPOLOGY);
        scheduler.advance(Duration.ofSeconds(74));
        assertThat(requested).hasSize(1);
        scheduler.advance(Duration.ofSeconds(1));
        assertThat(requested).hasSize(2);
        assertThat(requested.get(1)).isEqualTo(key(1, EventService.AV_TRANSPORT));
        scheduler.advance(Duration.ofSeconds(75));
        assertThat(requested).hasSize(3);
        scheduler.advance(Duration.ofSeconds(75));
        assertThat(requested).hasSize(4);
        assertThat(requested.subList(2, 4)).containsExactly(key(1, EventService.RENDERING_CONTROL),
            key(2, EventService.RENDERING_CONTROL));
        scheduler.advance(Duration.ofHours(1));
        assertThat(requested).hasSize(4);
    }

    @Test
    void aResyncRequestsEveryReadAtOnceIncludingTheAnchorsFavourites() {
        rig.health.reachable(rig.player(1), rig.health.mark(rig.player(1)));
        rig.health.reachable(rig.player(2), rig.health.mark(rig.player(2)));
        PlayerId anchor = rig.player(1).hashed().compareTo(rig.player(2).hashed()) < 0 ? rig.player(1)
            : rig.player(2);
        int waiting = scheduler.pendingTasks();
        recovery.resync();
        assertThat(requested).containsExactlyInAnyOrder(new LinkKey(anchor, EventService.ZONE_GROUP_TOPOLOGY),
            new LinkKey(anchor, EventService.CONTENT_DIRECTORY), key(1, EventService.AV_TRANSPORT),
            key(1, EventService.RENDERING_CONTROL), key(2, EventService.RENDERING_CONTROL));
        assertThat(scheduler.pendingTasks()).isEqualTo(waiting);
    }

    @Test
    void aResyncWithNoPlayerOnlineAsksForNoTopologyAndNoFavouritesRead() {
        recovery.resync();
        assertThat(requested).extracting(LinkKey::service).containsExactlyInAnyOrder(EventService.AV_TRANSPORT,
            EventService.RENDERING_CONTROL, EventService.RENDERING_CONTROL);
    }

    @Test
    void aResyncWithNoTopologyOrAfterStopDoesNothing() {
        new Recovery(rig.transport, new TopologyCache(topology -> { }), rig.health, new Anchors(), rig.told,
            requested::add, Runnable::run, scheduler, rig.clocks, TestTimings.normal()).resync();
        assertThat(requested).isEmpty();
        rig.health.reachable(rig.player(1), rig.health.mark(rig.player(1)));
        recovery.stop();
        recovery.resync();
        assertThat(requested).isEmpty();
    }

    @Test
    void reconciliationWithNoPlayerOnlineLeavesOutTheTopologyRead() {
        recovery.reconcile();
        scheduler.advance(Duration.ofMinutes(5));
        assertThat(requested).extracting(LinkKey::service).containsExactly(EventService.AV_TRANSPORT,
            EventService.RENDERING_CONTROL, EventService.RENDERING_CONTROL);
    }

    @Test
    void reconcilingWithNoTopologyDoesNothing() {
        new Recovery(rig.transport, new TopologyCache(topology -> { }), rig.health, new Anchors(), rig.told,
            requested::add, Runnable::run, scheduler, rig.clocks, TestTimings.normal()).reconcile();
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aPlayersTransportStateVolumeAndMuteAreAskedInParallel() throws Exception {
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo", new Held(gate,
            new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Recovery parallel = new Recovery(rig.transport, rig.cache, rig.health, new Anchors(), rig.told,
                requested::add, pool, scheduler, rig.clocks, TestTimings.normal());
            CompletableFuture<Void> probing = CompletableFuture.runAsync(parallel::probe, pool);
            // Done one after the other the volume would never be asked for, as the first call is held.
            Eventually.await("the volume and the mute to be asked for while the transport state is held",
                () -> rig.speaker(1).requests().stream().anyMatch(r -> r.soapAction().contains("#GetVolume"))
                    && rig.speaker(1).requests().stream().anyMatch(r -> r.soapAction().contains("#GetMute")));
            gate.countDown();
            probing.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        }
        assertThat(rig.count("GetTransportInfo")).isEqualTo(2);
        assertThat(rig.count("GetVolume")).isEqualTo(2);
        assertThat(rig.count("GetMute")).isEqualTo(2);
    }

    private Recovery queuedRecovery(List<Runnable> queue) {
        return new Recovery(rig.transport, rig.cache, rig.health, new Anchors(), rig.told,
            key -> request.accept(key), queue::add, scheduler, rig.clocks, TestTimings.normal());
    }

    @Test
    void aReconciliationReadHandedToTheExecutorBeforeStopIsNotRequestedAfterIt() {
        List<Runnable> queue = new ArrayList<>();
        Recovery queued = queuedRecovery(queue);
        queued.reconcile();
        scheduler.advance(Duration.ofMinutes(5));
        assertThat(queue).hasSize(3);

        queued.stop();
        queue.forEach(Runnable::run);

        assertThat(requested).isEmpty();
    }

    @Test
    void aReconciliationReadThatIsDueAfterStopIsNotEvenHandedToTheExecutor() {
        List<Runnable> queue = new ArrayList<>();
        Recovery queued = queuedRecovery(queue);
        queued.reconcile();
        queued.stop();

        scheduler.advance(Duration.ofMinutes(5));

        assertThat(queue).isEmpty();
        assertThat(requested).isEmpty();
    }

    @Test
    void aReconciliationReadHandedToTheExecutorIsRequestedWhenItRunsBeforeStop() {
        List<Runnable> queue = new ArrayList<>();
        queuedRecovery(queue).reconcile();
        scheduler.advance(Duration.ofMinutes(5));

        queue.forEach(Runnable::run);

        assertThat(requested).hasSize(3);
    }

    @Test
    void aProbeThatGetsErrorsButNoTimeoutNeverCountsAsATimeout() {
        for (int player = 1; player <= 2; player++) {
            rig.speaker(player).fail("GetTransportInfo", 500, "");
            rig.speaker(player).fail("GetVolume", 500, "");
            rig.speaker(player).fail("GetMute", 500, "");
        }

        rig.health.reachable(rig.player(1), rig.health.mark(rig.player(1)));
        rig.health.reachable(rig.player(2), rig.health.mark(rig.player(2)));

        for (int i = 0; i < 4; i++) {
            recovery.probe();
        }

        assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        assertThat(rig.transport.status(rig.player(2)).online()).isTrue();
    }

    @Test
    void aTransportStateThatCouldNotBeReadRequestsOnlyTheVolumeReads() {
        rig.speaker(1).fail("GetTransportInfo", 500, "");
        rig.speaker(2).fail("GetTransportInfo", 500, "");

        recovery.probe();

        assertThat(requested).containsExactlyInAnyOrder(key(1, EventService.RENDERING_CONTROL),
            key(2, EventService.RENDERING_CONTROL));
    }

    @Test
    void aVolumeThatCouldNotBeReadRequestsOnlyTheCoordinatorsTransportRead() {
        rig.speaker(1).fail("GetVolume", 500, "");
        rig.speaker(2).fail("GetVolume", 500, "");
        told(1, null, null, true);
        told(2, null, null, true);

        recovery.probe();

        assertThat(requested).containsExactly(key(1, EventService.AV_TRANSPORT));
    }

    @Test
    void aProbeWhoseChecksAreNotTakenEndsAndAsksForNothing() {
        Recovery refused = new Recovery(rig.transport, rig.cache, rig.health, new Anchors(), rig.told,
            requested::add, task -> {
                throw new java.util.concurrent.RejectedExecutionException("shut down");
            }, scheduler, rig.clocks, TestTimings.normal());
        refused.probe();
        assertThat(rig.count("GetTransportInfo")).isZero();
        assertThat(rig.topologyTriggers).hasValue(0);
        refused.stop();
    }

    @Test
    void theSweepAlsoReadsAMemberWhoseOwnWordContradictsTheTopology() {
        rig.cache.offer(Topologies.grouped(100, 1, 2));
        rig.told.update(rig.player(2), new PlayerReport(null, "", SourceKind.NONE, null, null, null,
            org.gregochr.home.sonos.device.TrackState.ABSENT, null, null, null));

        recovery.reconcile();
        scheduler.advance(TestTimings.normal().reconcilePeriod());

        assertThat(requested).contains(key(2, EventService.AV_TRANSPORT));
    }

    @Test
    void theSweepLeavesAMemberThatSaysItFollowsAlone() {
        rig.cache.offer(Topologies.grouped(100, 1, 2));
        rig.told.update(rig.player(2), new PlayerReport(null, "x-rincon:" + rig.player(1).uuid(), SourceKind.MEMBER,
            null, null, null, org.gregochr.home.sonos.device.TrackState.ABSENT, null, null, null));

        recovery.reconcile();
        scheduler.advance(TestTimings.normal().reconcilePeriod());

        assertThat(requested).contains(key(1, EventService.AV_TRANSPORT))
            .doesNotContain(key(2, EventService.AV_TRANSPORT));
    }

    @Test
    void aCoordinatorThatSaysItFollowsAnotherIsReadOnceInASweep() {
        rig.cache.offer(Topologies.grouped(100, 1, 2));
        rig.told.update(rig.player(1), following(2));

        recovery.reconcile();
        scheduler.advance(TestTimings.normal().reconcilePeriod());

        assertThat(requested).filteredOn(key(1, EventService.AV_TRANSPORT)::equals).hasSize(1);
    }

    @Test
    void aGroupWithNoCoordinatorHasNoMemberContradictingIt() {
        rig.cache.offer(new Topology(Topologies.of(100, 1, 2).players(),
            List.of(new Group(null, List.of(rig.player(1), rig.player(2)))), List.of(), List.of(), 100));
        rig.told.update(rig.player(2), following(1));

        recovery.reconcile();
        scheduler.advance(TestTimings.normal().reconcilePeriod());

        assertThat(requested).contains(key(1, EventService.RENDERING_CONTROL))
            .doesNotContain(key(2, EventService.AV_TRANSPORT));
    }

    private org.gregochr.home.sonos.device.PlayerReport following(int leader) {
        return new org.gregochr.home.sonos.device.PlayerReport(null, "x-rincon:" + rig.player(leader).uuid(),
            org.gregochr.home.sonos.device.SourceKind.MEMBER, null, null, null,
            org.gregochr.home.sonos.device.TrackState.ABSENT, null, null, null);
    }
}
