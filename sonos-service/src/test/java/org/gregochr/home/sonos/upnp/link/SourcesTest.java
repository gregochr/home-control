package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What counts as lost, and which read can make it up (ADR-0045). */
class SourcesTest {

    private static final PlayerReport REPORT = new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT,
        20, false, false);
    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);

    private final List<String> told = new ArrayList<>();
    /** Each set of losses the hub was given, apart from what follows from it. */
    private final List<String> lostSaid = new ArrayList<>();
    private final ListenerHub hub = new ListenerHub(Runnable::run);
    private final Sources sources = new Sources(hub, new TopologyCache(topology -> { }));

    SourcesTest() {
        hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void playerReport(PlayerId player, PlayerReport report) {
            }

            @Override
            public void householdChanged() {
            }

            @Override
            public void lost(Losses losses) {
                lostSaid.add("sources=" + losses.players().size() + " household=" + losses.topology());
                DeviceListener.super.lost(losses);
            }

            @Override
            public void topologyLost(long readSeq) {
                told.add("topology");
            }

            @Override
            public void favouritesLost() {
                told.add("favourites");
            }
        });
    }

    private static LinkKey key(PlayerId player, EventService service) {
        return new LinkKey(player, service);
    }

    @Test
    void aBrowseBegunBeforeALossOfTheFavouritesDoesNotMakeUpForIt() {
        long since = sources.favouritesLosses();
        sources.lost(key(ONE, EventService.CONTENT_DIRECTORY));

        assertThat(sources.favouritesHeard(since)).isFalse();
        assertThat(sources.doubted(EventService.CONTENT_DIRECTORY)).isTrue();

        assertThat(sources.favouritesHeard(sources.favouritesLosses())).isTrue();
        assertThat(sources.doubted(EventService.CONTENT_DIRECTORY)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(EventService.class)
    void everySourceIsUnheardAfterEverythingIsLost(EventService service) {
        sources.lostAll(List.of(ONE, TWO));

        assertThat(sources.unheard(key(ONE, service))).isTrue();
        assertThat(sources.unheard(key(TWO, service))).isTrue();
        assertThat(sources.losses(key(TWO, service))).isPositive();
    }

    @Test
    void theHouseholdsSourcesStartUnheard() {
        sources.startUnheard();

        assertThat(sources.unheard(key(ONE, EventService.ZONE_GROUP_TOPOLOGY))).isTrue();
        assertThat(sources.unheard(key(ONE, EventService.CONTENT_DIRECTORY))).isTrue();
        assertThat(sources.unheard(key(ONE, EventService.AV_TRANSPORT))).isFalse();
        assertThat(told).containsExactly("topology", "favourites");
    }

    @Test
    void aReadThatCannotVouchForAHeardSourceMakesItUnheard() {
        sources.lostIfHeard(key(ONE, EventService.AV_TRANSPORT));

        assertThat(sources.unheard(key(ONE, EventService.AV_TRANSPORT))).isTrue();
        assertThat(sources.losses(key(ONE, EventService.AV_TRANSPORT))).isEqualTo(1);
    }

    @Test
    void aRestoreRefusedForAPlayerHealthNeverCalledUsableLosesTheSource() {
        // never contacted: no loss was counted for it, as none of health's changes made it unusable
        sources.readsFrom(() -> true, player -> false);
        LinkKey transport = key(ONE, EventService.AV_TRANSPORT);

        assertThat(sources.restore(transport, sources.losses(transport), REPORT)).isFalse();

        assertThat(sources.unheard(transport)).isTrue();
        assertThat(sources.losses(transport)).isEqualTo(1);
    }

    @Test
    void aTopologyReadBegunBeforeALossDoesNotMakeItUp() {
        LinkKey topology = key(ONE, EventService.ZONE_GROUP_TOPOLOGY);
        long since = sources.losses(topology);
        sources.lost(topology);

        sources.topologyRead(topology, since, sources.readMark());

        assertThat(sources.unheard(topology)).isTrue();
    }

    @Test
    void theHouseholdsSourceIsOneWhicheverSpeakerIsAsked() {
        sources.lost(key(ONE, EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(sources.unheard(key(TWO, EventService.ZONE_GROUP_TOPOLOGY))).isTrue();
        assertThat(sources.unheard(key(TWO, EventService.CONTENT_DIRECTORY))).isFalse();
    }

    @Test
    void anotherSpeakersLossOfAHouseholdSourceTheAnchorStillHearsIsNone() {
        sources.anchor(() -> Optional.of(ONE));
        sources.liveness(key -> true);

        sources.lost(key(TWO, EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(sources.unheard(key(ONE, EventService.ZONE_GROUP_TOPOLOGY))).isFalse();
        assertThat(told).isEmpty();
    }

    @Test
    void withoutEventsNoOtherSpeakerIsAskedAtOnceForALossOfTheHouseholds() {
        List<LinkKey> asked = new ArrayList<>();
        sources.asks(asked::add);
        sources.anchor(() -> Optional.of(ONE));

        sources.lost(key(TWO, EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(asked).isEmpty();
    }

    @Test
    void aSpeakersOwnSourceIsLostThoughAnotherIsTheAnchor() {
        sources.anchor(() -> Optional.of(ONE));
        sources.liveness(key -> true);

        sources.lost(key(TWO, EventService.AV_TRANSPORT));

        assertThat(sources.unheard(key(TWO, EventService.AV_TRANSPORT))).isTrue();
    }

    @Test
    void onlyALostSourceWaitsForAReadAndOnlyWithoutEvents() {
        LinkKey topology = key(ONE, EventService.ZONE_GROUP_TOPOLOGY);
        assertThat(sources.awaitsARead(topology)).isFalse();

        sources.lost(topology);
        assertThat(sources.awaitsARead(topology)).isTrue();

        sources.liveness(key -> true);
        assertThat(sources.awaitsARead(topology)).isFalse();
    }

    @Test
    void aSilencedSpeakerWithOthersLeftTakesNothingOfTheHouseholds() {
        sources.silenced(List.of(ONE), false);

        assertThat(sources.unheard(key(ONE, EventService.ZONE_GROUP_TOPOLOGY))).isFalse();
        assertThat(sources.unheard(key(ONE, EventService.CONTENT_DIRECTORY))).isFalse();
        assertThat(lostSaid).containsExactly("sources=2 household=false");
    }

    @Test
    void everythingLostWithNoSpeakerStillTakesTheHouseholds() {
        sources.lostAll(List.of());

        assertThat(lostSaid).containsExactly("sources=0 household=true");
        assertThat(told).containsExactly("topology", "favourites");
    }

    @Test
    void withEventsTheLastSpeakerToBeSilencedTakesNothingOfTheHouseholds() {
        sources.liveness(key -> true);

        sources.silenced(List.of(ONE), true);

        assertThat(lostSaid).containsExactly("sources=2 household=false");
    }

    @Test
    void withEventsALossOfOneSpeakersOwnSourceAsksNothingOfTheAnchor() {
        List<LinkKey> asked = new ArrayList<>();
        sources.asks(asked::add);
        sources.anchor(() -> Optional.of(ONE));
        sources.liveness(key -> true);

        sources.lost(key(TWO, EventService.AV_TRANSPORT));
        sources.lost(key(TWO, EventService.RENDERING_CONTROL));

        assertThat(asked).isEmpty();
    }
}
