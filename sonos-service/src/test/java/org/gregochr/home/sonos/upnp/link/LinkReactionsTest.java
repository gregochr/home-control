package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LinkReactionsTest {

    private SubHarness h;
    private final TopologyCache cache = new TopologyCache(topology -> { });
    private final List<LinkKey> reads = new ArrayList<>();
    private final List<PlayerId> probed = new ArrayList<>();
    private LinkReactions reactions;
    private Topology topology;

    @BeforeEach
    void start() {
        h = new SubHarness(TestTimings.normal(), false);
        for (EventService service : EventService.values()) {
            h.speaker.always(FakeSpeaker.subscribe(GenaClient.path(service)), granted("uuid:FAKE-SID-1", 1800));
        }
        reactions = new LinkReactions(h.health, cache, new Anchors(), h.manager, reads::add,
            probed::add,
            new HouseholdReads(new Sources(new ListenerHub(Runnable::run), cache), key -> false, key -> { }),
            h.clock.ticker(), h.scheduler, Runnable::run);
        topology = Topologies.of(1, Map.of(1, h.address().getPort(), 2, h.address().getPort()), 1, 2);
    }

    @AfterEach
    void stop() {
        h.close();
    }

    private void publish() {
        cache.offer(topology);
        reactions.topologyChanged(topology);
    }

    @Test
    void aNewTopologyTracksItsPlayersProbesEachNewOneOnceAndForgetsTheOthers() {
        h.health.track(FakeIds.player(9));
        publish();
        assertThat(probed).containsExactlyInAnyOrder(FakeIds.player(2));
        assertThat(h.health.counts().players()).isEqualTo(2);
        reactions.topologyChanged(topology);
        assertThat(probed).hasSize(1);
        assertThat(h.seen("SUBSCRIBE")).isEmpty();
    }

    @Test
    void anOnlinePlayerIsSubscribedToItsServicesAndTheAnchorToTheTwoMore() {
        publish();
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        reactions.statusChanged(SubHarness.PLAYER);
        assertThat(h.seen("SUBSCRIBE")).extracting(FakeSpeaker.Recorded::path).containsExactlyInAnyOrder(
            GenaClient.path(EventService.AV_TRANSPORT), GenaClient.path(EventService.RENDERING_CONTROL),
            GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY), GenaClient.path(EventService.CONTENT_DIRECTORY));
    }

    @Test
    void aPlayerThatComesBackOnlineGetsAFullReadOfEachServiceItHolds() {
        publish();
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        reactions.statusChanged(SubHarness.PLAYER);
        assertThat(reads).containsExactlyInAnyOrder(
            new LinkKey(SubHarness.PLAYER, EventService.AV_TRANSPORT),
            new LinkKey(SubHarness.PLAYER, EventService.RENDERING_CONTROL),
            new LinkKey(SubHarness.PLAYER, EventService.ZONE_GROUP_TOPOLOGY),
            new LinkKey(SubHarness.PLAYER, EventService.CONTENT_DIRECTORY));
    }

    @Test
    void aPlayerThatIsNotTheAnchorGetsOnlyItsOwnServicesRead() {
        publish();
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        h.health.reachable(FakeIds.player(2), h.health.mark(FakeIds.player(2)));
        PlayerId anchor = new Anchors().of(topology, id -> true).orElseThrow().id();
        PlayerId other = anchor.equals(SubHarness.PLAYER) ? FakeIds.player(2) : SubHarness.PLAYER;
        reactions.statusChanged(other);
        assertThat(reads).containsExactlyInAnyOrder(new LinkKey(other, EventService.AV_TRANSPORT),
            new LinkKey(other, EventService.RENDERING_CONTROL));
    }

    @Test
    void aPlayerBackAgainWithinTenSecondsIsReadOnceMoreWhenTheyAreOver() {
        publish();
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        reactions.statusChanged(SubHarness.PLAYER);
        reads.clear();

        reactions.statusChanged(SubHarness.PLAYER);
        reactions.statusChanged(SubHarness.PLAYER);
        assertThat(reads).isEmpty();
        h.scheduler.advance(ReturnReads.SPACING);

        assertThat(reads).hasSize(4);
    }

    @Test
    void aPlayerThatLeftTheTopologyAndCameBackIsReadAtOnce() {
        publish();
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        reactions.statusChanged(SubHarness.PLAYER);
        reactions.statusChanged(SubHarness.PLAYER);
        Topology without = Topologies.of(2, Map.of(2, h.address().getPort()), 2);
        cache.offer(without);
        reactions.topologyChanged(without);
        topology = Topologies.of(3, Map.of(1, h.address().getPort(), 2, h.address().getPort()), 1, 2);
        publish();
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        reads.clear();

        reactions.statusChanged(SubHarness.PLAYER);

        assertThat(reads).hasSize(4);
    }

    /** Which player anchors is asked as the read is made, not as it was asked for. */
    @Test
    void aReadThatWaitedAsksForTheAnchorsTwoOnlyOfWhoeverAnchorsThen() {
        publish();
        PlayerId first = lowerHashed();
        PlayerId second = higherHashed();
        h.health.reachable(second, h.health.mark(second));
        reactions.statusChanged(second);
        // asked again inside its ten seconds, as the anchor: this one waits
        reactions.statusChanged(second);
        h.health.reachable(first, h.health.mark(first));
        h.health.hardFailure(second, h.health.mark(second));
        reactions.statusChanged(second);
        h.health.reachable(second, h.health.mark(second));
        reactions.statusChanged(second);
        reads.clear();

        h.scheduler.advance(ReturnReads.SPACING);

        assertThat(reads).containsExactlyInAnyOrder(new LinkKey(second, EventService.AV_TRANSPORT),
            new LinkKey(second, EventService.RENDERING_CONTROL));
    }

    private static PlayerId lowerHashed() {
        return FakeIds.player(1).hashed().compareTo(FakeIds.player(2).hashed()) < 0 ? FakeIds.player(1)
            : FakeIds.player(2);
    }

    private static PlayerId higherHashed() {
        return lowerHashed().equals(FakeIds.player(1)) ? FakeIds.player(2) : FakeIds.player(1);
    }

    private long subscribesTo(EventService service) {
        return h.seen("SUBSCRIBE").stream().filter(request -> request.path().equals(GenaClient.path(service))).count();
    }

    @Test
    void theAnchorStaysPutWhenAPlayerWithALowerIdComesOnlineLater() {
        publish();
        PlayerId high = higherHashed();
        PlayerId low = lowerHashed();
        h.health.reachable(high, h.health.mark(high));
        reactions.statusChanged(high);
        assertThat(subscribesTo(EventService.ZONE_GROUP_TOPOLOGY)).isEqualTo(1);
        reads.clear();
        h.health.reachable(low, h.health.mark(low));
        reactions.statusChanged(low);
        reactions.topologyChanged(topology);
        assertThat(subscribesTo(EventService.ZONE_GROUP_TOPOLOGY)).isEqualTo(1);
        assertThat(subscribesTo(EventService.CONTENT_DIRECTORY)).isEqualTo(1);
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
        assertThat(reads).containsExactlyInAnyOrder(new LinkKey(low, EventService.AV_TRANSPORT),
            new LinkKey(low, EventService.RENDERING_CONTROL));
    }

    @Test
    void whenTheAnchorGoesOfflineItsSubscriptionsMoveAndTheOfflineSpeakerIsNotAskedToUnsubscribe() {
        h.speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY)),
            new FakeSpeaker.Answer(200, "", Map.of()));
        h.speaker.always(FakeSpeaker.unsubscribe(GenaClient.path(EventService.CONTENT_DIRECTORY)),
            new FakeSpeaker.Answer(200, "", Map.of()));
        publish();
        PlayerId anchor = lowerHashed();
        PlayerId other = higherHashed();
        h.health.reachable(anchor, h.health.mark(anchor));
        h.health.reachable(other, h.health.mark(other));
        reactions.statusChanged(anchor);
        reactions.statusChanged(other);
        assertThat(subscribesTo(EventService.ZONE_GROUP_TOPOLOGY)).isEqualTo(1);
        h.health.hardFailure(anchor, h.health.mark(anchor));
        reactions.statusChanged(anchor);
        reactions.statusChanged(anchor);
        reactions.topologyChanged(topology);
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
        // The player that took over is now the anchor.
        assertThat(subscribesTo(EventService.ZONE_GROUP_TOPOLOGY)).isEqualTo(2);
        assertThat(subscribesTo(EventService.CONTENT_DIRECTORY)).isEqualTo(2);
        // And it stays the anchor when the old one is back.
        h.health.reachable(anchor, h.health.mark(anchor));
        reactions.statusChanged(anchor);
        assertThat(subscribesTo(EventService.ZONE_GROUP_TOPOLOGY)).isEqualTo(2);
        assertThat(h.seen("UNSUBSCRIBE")).isEmpty();
    }

    @Test
    void anOfflinePlayerIsNeitherSubscribedNorRead() {
        publish();
        reactions.statusChanged(SubHarness.PLAYER);
        assertThat(h.seen("SUBSCRIBE")).isEmpty();
        assertThat(reads).isEmpty();
    }

    @Test
    void aPlayerWhoseApiIsDisabledIsNeitherSubscribedNorRead() {
        publish();
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        h.health.apiDisabled(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        reactions.statusChanged(SubHarness.PLAYER);
        assertThat(h.seen("SUBSCRIBE")).isEmpty();
        assertThat(reads).isEmpty();
    }

    @Test
    void withNoTopologyYetAPlayerComingOnlineIsStillReadButNothingIsSubscribed() {
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        reactions.statusChanged(SubHarness.PLAYER);
        assertThat(h.seen("SUBSCRIBE")).isEmpty();
        assertThat(reads).containsExactlyInAnyOrder(new LinkKey(SubHarness.PLAYER, EventService.AV_TRANSPORT),
            new LinkKey(SubHarness.PLAYER, EventService.RENDERING_CONTROL));
    }

    @Test
    void theOtherListenerCallsAreNotForTheLinkItself() {
        reactions.playerReport(SubHarness.PLAYER, PlayerReport.empty());
        reactions.favouritesChanged();
        reactions.householdChanged();
        assertThat(reads).isEmpty();
        assertThat(h.seen("SUBSCRIBE")).isEmpty();
    }

    @Test
    void aPlayerThatMovesHasItsCountedSilenceCleared() {
        publish();
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        h.health.silent(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        // The new address answers SUBSCRIBEs too: a refused one would mark the player offline by itself.
        try (FakeSpeaker moved = FakeSpeaker.start()) {
            for (EventService service : EventService.values()) {
                moved.always(FakeSpeaker.subscribe(GenaClient.path(service)), granted("uuid:FAKE-SID-1", 1800));
            }
            topology = Topologies.of(2, Map.of(1, moved.address().getPort(), 2, h.address().getPort()), 1, 2);
            publish();
            h.clock.advance(PlayerHealth.SILENCE_APART);
            h.health.silent(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
            assertThat(h.health.status(SubHarness.PLAYER).online()).isTrue();
        }
    }

    @Test
    void anOfflinePlayerThatTheTopologyMovesIsCheckedAtOnce() {
        publish();
        h.health.hardFailure(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));
        RecordedAsks asked = new RecordedAsks();
        h.health.watch(asked);
        topology = Topologies.of(2, Map.of(1, h.address().getPort() + 1, 2, h.address().getPort()), 1, 2);
        publish();
        assertThat(asked.calls).contains("at once");
    }

    @Test
    void aPlayerWhoseLeaderChangedIsReadOnceAndNotAgainUntilItChangesAgain() {
        publish();
        LinkKey member = new LinkKey(FakeIds.player(2), EventService.AV_TRANSPORT);
        assertThat(reads).as("the first topology is no change").isEmpty();

        reactions.topologyChanged(Topologies.grouped(2, 1, 2));
        reactions.topologyChanged(Topologies.grouped(3, 1, 2));
        assertThat(reads).containsExactly(member);

        reactions.topologyChanged(Topologies.of(4, 1, 2));
        assertThat(reads).containsExactly(member, member);
    }

    @Test
    void aTopologyThatFindsAnotherAnchorHasItAskedForTheHouseholds() {
        List<LinkKey> household = new ArrayList<>();
        LinkReactions asking = new LinkReactions(h.health, cache, new Anchors(), h.manager, reads::add, probed::add,
            new HouseholdReads(new Sources(new ListenerHub(Runnable::run), cache), key -> false, household::add),
            h.clock.ticker(), h.scheduler, Runnable::run);
        cache.offer(topology);
        asking.topologyChanged(topology);
        h.health.reachable(SubHarness.PLAYER, h.health.mark(SubHarness.PLAYER));

        asking.topologyChanged(topology);

        assertThat(household).containsExactly(new LinkKey(SubHarness.PLAYER, EventService.ZONE_GROUP_TOPOLOGY),
            new LinkKey(SubHarness.PLAYER, EventService.CONTENT_DIRECTORY));
    }

    /** A check may be over before the next player is named, and nobody is left only once each has been checked. */
    @Test
    void everyNamedPlayerIsTrackedBeforeAnyIsChecked() {
        List<Integer> trackedAtEachProbe = new ArrayList<>();
        LinkReactions asking = new LinkReactions(h.health, cache, new Anchors(), h.manager, reads::add,
            player -> trackedAtEachProbe.add(h.health.counts().players()),
            new HouseholdReads(new Sources(new ListenerHub(Runnable::run), cache), key -> false, key -> { }),
            h.clock.ticker(), h.scheduler, Runnable::run);
        Topology others = Topologies.of(2, Map.of(3, h.address().getPort(), 4, h.address().getPort()), 3, 4);
        cache.offer(others);

        asking.topologyChanged(others);

        assertThat(trackedAtEachProbe).containsExactly(2, 2);
    }

    /** A probe runs on a thread of its own: what it finds of one player must not come between the others. */
    @Test
    void aCheckThatEndsAsAPlayerIsForgottenFindsTheNewOnesTracked() {
        PlayerId gone = FakeIds.player(3);
        PlayerId settled = FakeIds.player(4);
        PlayerId added = FakeIds.player(5);
        h.health.track(gone);
        h.health.track(settled);
        List<Boolean> nobodyLeft = new ArrayList<>();
        h.health.onUnusable((players, nobody) -> nobodyLeft.add(nobody));
        h.health.watch(new HealthWatcher() {
            @Override
            public void ask(PlayerId player) {
            }

            @Override
            public void askAtOnce(PlayerId player) {
            }

            @Override
            public void turned(PlayerId player) {
            }

            @Override
            public void forgotten(PlayerId player) {
                h.health.hardFailure(settled, h.health.mark(settled));
            }
        });
        Topology others = Topologies.of(2, Map.of(4, h.address().getPort(), 5, h.address().getPort()), 4, 5);
        cache.offer(others);

        reactions.topologyChanged(others);

        assertThat(h.health.tracks(added)).isTrue();
        assertThat(nobodyLeft).doesNotContain(true);
    }
}
