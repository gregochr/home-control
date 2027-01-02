package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A report stands by nothing whose loss has been counted, told or not (ADR-0045). Each loss here is counted and told
 * to nobody, and the report is made for another reason.
 */
class CountedLossReportTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;

    @BeforeEach
    void start() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        states.favouritesLoaded(List.of());
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 20, false, false));
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "", SourceKind.NONE, "", null, null,
            TrackState.CLEARED, null, null, null, null, ""));
    }

    private List<String> unknown() {
        return ((RoomState) sink.latest().get(ROOM_1)).unknown().names();
    }

    private List<String> homeUnknown() {
        return ((HomeState) sink.latest().get(SonosKinds.HOME)).unknown().names();
    }

    /** Anything that makes a report without telling of a loss. */
    private void report() {
        sonos.statusChanged(1);
    }

    @Test
    void whatIsReadLiveIsReadBeforeTheDoubtIsLookedAt() {
        sonos.householdRead = () -> {
            // a loss counted and a new grouping cached while the report is being made
            sonos.countLost(0, EventService.ZONE_GROUP_TOPOLOGY);
            sonos.household(new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN, List.of(), null, 2, false,
                false));
        };

        report();

        HomeState home = (HomeState) sink.latest().get(SonosKinds.HOME);
        assertThat(home.playersFound()).isEqualTo(2);
        assertThat(home.unknown().names()).contains("playersFound");
    }

    @Test
    void onceTheLossesAreTakenInWhatWasDoubtedForThatAloneIsReportedKnownAgain() {
        sonos.countLost(0, EventService.ZONE_GROUP_TOPOLOGY);
        report();
        sonos.madeUp();

        states.lossesTakenIn();

        assertThat(homeUnknown()).doesNotContain("playersFound", "unresolved");
        assertThat(unknown()).doesNotContain("coordinator", "members");
    }

    @Test
    void aPlayersStatusIsReadBeforeTheDoubtIsLookedAt() {
        sonos.statusRead = player -> sonos.countLost(1, EventService.AV_TRANSPORT);

        states.lossesTakenIn();

        assertThat(unknown()).contains("playback");
    }

    @Test
    void aCoordinatorsStatusIsReadBeforeTheDoubtIsLookedAt() {
        sonos.publish(Topologies.grouped(2, 1, 2));
        ResourceId member = SonosKinds.room(ResourceKey.of("room_2"));
        assertThat(((RoomState) sink.latest().get(member)).unknown().names()).doesNotContain("playback");
        AtomicReference<PlayerId> before = new AtomicReference<>();
        // counted only as the member's report reads its coordinator, which it does straight after its own player
        sonos.statusRead = player -> {
            if (FakeIds.player(1).equals(player) && FakeIds.player(2).equals(before.getAndSet(player))) {
                sonos.countLost(1, EventService.AV_TRANSPORT);
            } else {
                before.set(player);
            }
        };

        states.lossesTakenIn();

        assertThat(((RoomState) sink.latest().get(member)).unknown().names()).contains("playback");
    }

    @Test
    void theGroupingCountedLostTakesPlayersFoundCoordinatorAndMembers() {
        assertThat(homeUnknown()).doesNotContain("playersFound", "unresolved");
        assertThat(unknown()).doesNotContain("coordinator", "members");

        sonos.countLost(0, EventService.ZONE_GROUP_TOPOLOGY);
        report();

        assertThat(homeUnknown()).contains("playersFound", "unresolved");
        // a room that leads itself still knows what it plays by its own transport
        assertThat(unknown()).contains("coordinator", "members").doesNotContain("playback", "volume");
    }

    @Test
    void theFavouritesCountedLostTakeTheFavouriteAndWhatIsUnresolved() {
        states.favouritesLoaded(List.of(new Favourite("FV:2/1", "Invented", FavouriteType.INSTANT_PLAY,
            "x-test:invented", "<DIDL/>", "", "", null)));
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-test:invented", SourceKind.RADIO,
            "x-test:invented", null, null, TrackState.CLEARED, null, null, null, null, ""));
        assertThat(((RoomState) sink.latest().get(ROOM_1)).favourite()).isEqualTo("invented");
        assertThat(unknown()).doesNotContain("favourite");

        sonos.countLost(0, EventService.CONTENT_DIRECTORY);
        report();

        assertThat(homeUnknown()).contains("unresolved").doesNotContain("playersFound");
        assertThat(unknown()).contains("favourite").doesNotContain("playback", "volume", "members");
    }

    @ParameterizedTest
    @EnumSource(value = EventService.class, names = {"AV_TRANSPORT", "RENDERING_CONTROL"})
    void aPlayersOwnSourceCountedLostTakesWhatItTells(EventService service) {
        sonos.countLost(1, service);
        report();

        if (service == EventService.AV_TRANSPORT) {
            assertThat(unknown()).contains("playback", "source", "track").doesNotContain("volume", "members");
        } else {
            assertThat(unknown()).contains("volume", "muted", "fixedVolume").doesNotContain("playback", "members");
        }
    }

    @Test
    void theLookChangesNothingOfWhatHasBeenTold() {
        sonos.countLost(1, EventService.AV_TRANSPORT);
        sonos.countLost(0, EventService.ZONE_GROUP_TOPOLOGY);
        report();

        sonos.madeUp();
        report();

        assertThat(unknown()).doesNotContain("playback", "coordinator", "members");
    }
}
