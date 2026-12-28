package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the service does not know yet, it says in {@code unknown}; a null member not named there is empty. */
class RoomUnknownTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));
    private static final String STATION = "x-rincon-mp3radio://radio.invalid/one";
    private static final String QUEUE = "x-rincon-queue:" + FakeIds.PLAYER_1 + "#0";

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;

    @BeforeEach
    void start() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        sonos.publish(Topologies.of(1, 1));
    }

    private RoomState room(ResourceId id) {
        return (RoomState) sink.latest().get(id);
    }

    private List<String> unknown() {
        return room(ROOM_1).unknown().names();
    }

    private HomeState home() {
        return (HomeState) sink.latest().get(SonosKinds.HOME);
    }

    private static PlayerReport playing(String uri, SourceKind source, String enqueued) {
        return new PlayerReport(TransportState.PLAYING, uri, source, "", null, null, TrackState.CLEARED, null, null,
            null, null, enqueued);
    }

    private static PlayerReport sound() {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 20, false, false);
    }

    @Test
    void beforeAnySpeakerReportEveryMemberOfItsOwnAndItsCoordinatorIsUnknown() {
        assertThat(unknown()).containsExactly("art", "favourite", "fixedVolume", "item", "muted", "playback",
            "source", "streamTitle", "track", "volume");
    }

    @Test
    void readAsEmptyIsKnown() {
        sonos.report(1, playing("", SourceKind.NONE, ""));
        sonos.report(1, sound());

        assertThat(unknown()).isEmpty();
        assertThat(room(ROOM_1).track()).isNull();
        assertThat(room(ROOM_1).favourite()).isNull();
    }

    @Test
    void readAsAValueIsKnown() {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, STATION, SourceKind.RADIO, "", null, null,
            new TrackState.Present(new Track("Invented Song", null, null)), 20, false, false, null, null));

        assertThat(unknown()).containsExactly("streamTitle");
        assertThat(room(ROOM_1).volume()).isEqualTo(20);
    }

    @Test
    void aFirstReadOfTheVolumeAloneLeavesWhatItDidNotReadUnknownUntilItWorks() {
        sonos.report(1, sound());
        assertThat(unknown()).containsExactly("art", "favourite", "item", "playback", "source", "streamTitle",
            "track");

        sonos.report(1, playing("", SourceKind.NONE, null));

        assertThat(unknown()).isEmpty();
    }

    @Test
    void aQueueWhoseOriginHasNotBeenSaidIsNotYetAnyFavouriteOrItem() {
        sonos.report(1, sound());
        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, null));
        assertThat(unknown()).containsExactly("favourite", "item", "streamTitle");

        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, ""));

        assertThat(unknown()).isEmpty();
    }

    @Test
    void theArtIsUnknownUntilWhatItComesFromHasBeenSaid() {
        sonos.report(1, new PlayerReport(TransportState.STOPPED, "", SourceKind.NONE, null, null, null,
            TrackState.CLEARED, 20, false, false, null, null));
        assertThat(unknown()).containsExactly("art");

        sonos.report(1, playing("", SourceKind.NONE, null));

        assertThat(unknown()).isEmpty();
    }

    @Test
    void aStationThatWasThereBeforeThisRunMayOrMayNotBeAStreamItStarted() {
        sonos.report(1, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));
        assertThat(unknown()).containsExactly("streamTitle");

        sonos.report(1, playing("x-rincon-mp3radio://radio.invalid/two", SourceKind.RADIO, null));
        assertThat(unknown()).isEmpty();
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).isEmpty();
    }

    @Test
    void whatThisRunPlayedItKnowsEvenIfItWasThereBefore() {
        sonos.report(1, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        states.playedStream(FakeIds.player(1), "A title", STATION);

        assertThat(unknown()).isEmpty();
        assertThat(room(ROOM_1).streamTitle()).isEqualTo("A title");
    }

    @Test
    void whatStartsFromAnEmptyRoomWasNotThereBefore() {
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE, null));

        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).isEmpty();
    }

    @Test
    void twoFavouritesForOneStationThatWasThereBeforeAreUnknownNotNone() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning"), favourite("FV:2", "Evening")));
        sonos.report(1, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));
        assertThat(unknown()).containsExactly("favourite", "streamTitle");

        states.playedFavourite(FakeIds.player(1), "evening", STATION);

        assertThat(unknown()).isEmpty();
        assertThat(room(ROOM_1).favourite()).isEqualTo("evening");
    }

    @Test
    void oneFavouriteForTheStationIsNamedWhoeverStartedIt() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning")));
        sonos.report(1, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).containsExactly("streamTitle");
        assertThat(room(ROOM_1).favourite()).isEqualTo("morning");
    }

    @Test
    void aGroupMemberKnowsWhatItsCoordinatorHasSaidAndNoMore() {
        sonos.publish(Topologies.of(2, 1, 2));
        sonos.report(2, sound());
        sonos.report(2, playing("", SourceKind.NONE, null));
        assertThat(room(ROOM_2).unknown().names()).isEmpty();

        sonos.publish(Topologies.grouped(3, 1, 2));

        assertThat(room(ROOM_2).unknown().names()).containsExactly("art", "favourite", "item", "playback", "source",
            "streamTitle", "track");
        sonos.report(1, playing("", SourceKind.NONE, null));
        assertThat(room(ROOM_2).unknown().names()).isEmpty();
    }

    @Test
    void aSpeakerNotYetReachedIsNotKnownToBeOfflineOrAllowed() {
        sonos.status(1, new PlayerStatus(false, false, false));
        assertThat(unknown()).contains("online", "apiDisabled");
        assertThat(home().unknown().names()).containsExactly("apiDisabled", "online");

        sonos.status(1, new PlayerStatus(false, false, true));

        assertThat(unknown()).doesNotContain("online", "apiDisabled");
        assertThat(home().unknown().names()).isEmpty();
    }

    @Test
    void theHomeKnowsNothingOfDiscoveryUntilARoundHasEnded() {
        sonos.household(new HouseholdStatus(Discovery.NONE, HouseholdChoice.NONE_FOUND, List.of(), null, 0, false,
            false, false));
        sonos.householdChanged();
        assertThat(home().unknown().names()).containsExactly("apiDisabled", "discovery", "id", "online",
            "playersFound", "unresolved");

        sonos.household(new HouseholdStatus(Discovery.NONE, HouseholdChoice.NONE_FOUND, List.of(), null, 0, false,
            false));
        sonos.householdChanged();

        assertThat(home().unknown().names()).isEmpty();
    }

    @Test
    void whatIsUnresolvedIsNotKnownUntilTheFavouritesHaveBeenRead() {
        sonos.household(new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN, List.of(), null, 1, false,
            false));
        sonos.householdChanged();
        assertThat(home().unknown().names()).containsExactly("unresolved");

        states.favouritesLoaded(List.of());

        assertThat(home().unknown().names()).isEmpty();
    }

    @Test
    void aSleepingSpeakerKeepsNothingSoNothingOfItIsSaidToBeEmpty() {
        assertThat(RoomState.asleep("R").unknown().names()).containsExactly("art", "favourite", "fixedVolume", "item",
            "muted", "playback", "source", "streamTitle", "track", "volume");
    }

    private static Favourite favourite(String id, String title) {
        return new Favourite(id, title, FavouriteType.INSTANT_PLAY, STATION, "", "", "", null);
    }
}
