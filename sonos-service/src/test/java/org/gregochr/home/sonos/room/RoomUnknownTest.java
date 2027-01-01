package org.gregochr.home.sonos.room;

import org.gregochr.home.sonos.device.FavouriteIds;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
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
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.ParameterizedTest;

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

        assertThat(unknown()).containsExactly("favourite", "streamTitle");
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
        states.favouritesLoaded(List.of());
        sonos.report(1, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));
        assertThat(unknown()).containsExactly("streamTitle");

        sonos.report(1, playing("x-rincon-mp3radio://radio.invalid/two", SourceKind.RADIO, null));
        assertThat(unknown()).isEmpty();
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).as("once found, always in doubt: no order of events is relied on")
            .containsExactly("streamTitle");
    }

    /** This run saw something else loaded first, so it knows it did not start the stream: it has no title. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "")
    void aStreamBegunAfterAQueueWasSeenIsNotOneFoundLoadedWhetherOrNotTheQueuesSourceWasSaid(String enqueued) {
        states.favouritesLoaded(List.of());
        sonos.report(1, sound());
        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, enqueued));

        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).isEmpty();
        assertThat(room(ROOM_1).streamTitle()).isNull();
    }

    /** An entry left out for want of a key is still a favourite at that address, and may be the one playing. */
    @Test
    void aTwinThatHasNoKeyStillSharesTheAddress() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning"), favourite("FV:2", "???")));
        sonos.report(1, sound());

        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).contains("favourite");
        assertThat(room(ROOM_1).favourite()).isEqualTo("morning");
    }

    /** That a member follows another says nothing of what is loaded, so what it takes over is its first word. */
    @Test
    void aStreamAMemberTakesOverIsItsFirstWordOfWhatIsLoaded() {
        states.favouritesLoaded(List.of());
        sonos.publish(Topologies.grouped(2, 1, 2));
        sonos.report(2, sound());
        sonos.report(2, playing("x-rincon:" + FakeIds.PLAYER_1, SourceKind.MEMBER, null));
        sonos.publish(Topologies.of(3, 1, 2));

        sonos.report(2, playing(STATION, SourceKind.RADIO, null));

        assertThat(room(ROOM_2).unknown().names()).containsExactly("streamTitle");
    }

    @Test
    void aStreamFoundLoadedStaysUntoldWhenAnotherCoordinatorTakesItOver() {
        states.favouritesLoaded(List.of());
        sonos.publish(Topologies.of(2, 1, 2));
        sonos.report(1, sound());
        sonos.report(2, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));
        sonos.report(2, playing("", SourceKind.NONE, null));

        sonos.report(2, playing(STATION, SourceKind.RADIO, null));

        assertThat(room(ROOM_2).unknown().names()).containsExactly("streamTitle");
    }

    @Test
    void noFavouriteCanBeToldUntilTheListHasBeenReadAndThenItIsMatchOrNoMatch() {
        sonos.report(1, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));
        assertThat(unknown()).containsExactly("favourite", "streamTitle");

        states.favouritesLoaded(List.of(favourite("FV:1", "Morning")));
        assertThat(unknown()).containsExactly("streamTitle");
        assertThat(room(ROOM_1).favourite()).isEqualTo("morning");

        states.favouritesLoaded(List.of());
        assertThat(unknown()).containsExactly("streamTitle");
        assertThat(room(ROOM_1).favourite()).isNull();
    }

    @Test
    void aQueueFilledFromAContainerNamesNoFavouriteUntilTheListHasBeenRead() {
        sonos.report(1, sound());
        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, "x-rincon-cpcontainer:1006206cinvented"));

        assertThat(room(ROOM_1).favourite()).isNull();
        assertThat(unknown()).containsExactly("favourite");

        states.favouritesLoaded(List.of());
        assertThat(unknown()).isEmpty();
    }

    @Test
    void twoFavouritesAtOneAddressCannotBeToldApartWheneverTheStationBegan() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning"), favourite("FV:2", "Evening")));
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE, null));

        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).containsExactly("favourite");
    }

    @Test
    void whatASleeperOrOneThatLeftHadSaidCountsForNothingWhenItComesBack() {
        sonos.publish(Topologies.of(2, 1, 2));
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE, null));
        assertThat(unknown()).isEmpty();

        sonos.publish(Topologies.of(3, 2));
        sonos.publish(Topologies.of(4, 1, 2));

        assertThat(unknown()).containsExactly("art", "favourite", "fixedVolume", "item", "muted", "playback",
            "source", "streamTitle", "track", "volume");
    }

    @Test
    void whatASpeakerThatStoppedAnsweringHadSaidCountsForNothing() {
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE, null));

        sonos.status(1, new PlayerStatus(false, false));
        sonos.status(1, new PlayerStatus(true, false));

        assertThat(unknown()).contains("playback", "volume");
    }

    @Test
    void anUnjoinedRoomWhoseTransportStillFollowsAnotherSaysNothingOfWhatPlays() {
        sonos.publish(Topologies.of(2, 1, 2));
        sonos.report(1, sound());

        sonos.report(1, playing("x-rincon:" + FakeIds.player(2).uuid(), SourceKind.MEMBER, null));

        assertThat(unknown()).containsExactly("art", "favourite", "item", "playback", "source", "streamTitle",
            "track");
        assertThat(room(ROOM_1).source()).as("what the coordinator says, not stood by").isEqualTo("other");
    }

    @Test
    void aJoinedRoomWhoseTransportStillPlaysItsOwnSaysNothingOfWhatPlays() {
        sonos.report(2, sound());
        sonos.report(2, playing("", SourceKind.NONE, null));
        sonos.report(1, playing("", SourceKind.NONE, null));
        sonos.report(2, playing(STATION, SourceKind.RADIO, null));

        sonos.publish(Topologies.grouped(3, 1, 2));

        assertThat(room(ROOM_2).unknown().names()).containsExactly("art", "favourite", "item", "playback", "source",
            "streamTitle", "track");
        sonos.report(2, playing("x-rincon:" + FakeIds.player(1).uuid(), SourceKind.MEMBER, null));
        assertThat(room(ROOM_2).unknown().names()).isEmpty();
    }

    @Test
    void aQueueFoundAfterALostEventHasNoOriginUntilAnEventGivesIt() {
        sonos.report(1, sound());
        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, ""));
        assertThat(unknown()).isEmpty();

        sonos.eventsLost(1);
        sonos.heard(1, EventService.AV_TRANSPORT, playing(QUEUE, SourceKind.QUEUE, null));
        assertThat(unknown()).containsExactly("favourite", "item", "streamTitle");

        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, ""));
        assertThat(unknown()).isEmpty();
    }

    @Test
    void whatWasThereBeforeStaysInDoubtThoughThisRunHasPlayedItSince() {
        states.favouritesLoaded(List.of());
        sonos.report(1, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        states.playedStream(FakeIds.player(1), "A title", STATION);

        assertThat(unknown()).containsExactly("streamTitle");
        assertThat(room(ROOM_1).streamTitle()).isEqualTo("A title");
    }

    @Test
    void whatStartsFromAnEmptyRoomWasNotThereBefore() {
        states.favouritesLoaded(List.of());
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE, null));

        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).isEmpty();
    }

    @Test
    void twoFavouritesForOneStationAreUnknownWhoeverPlayedOne() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning"), favourite("FV:2", "Evening")));
        sonos.report(1, sound());
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));
        assertThat(unknown()).containsExactly("favourite", "streamTitle");

        states.playedFavourite(FakeIds.player(1), "evening", STATION);

        assertThat(unknown()).containsExactly("favourite", "streamTitle");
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
        assertThat(room(ROOM_2).unknown().names()).as("its own transport has not yet said it follows")
            .contains("playback", "source", "track");
        sonos.report(2, playing("x-rincon:" + FakeIds.player(1).uuid(), SourceKind.MEMBER, null));
        assertThat(room(ROOM_2).unknown().names()).isEmpty();
    }

    @Test
    void aSpeakerNotYetReachedIsNotKnownToBeOfflineOrAllowed() {
        sonos.status(1, PlayerStatus.UNCONTACTED);
        assertThat(unknown()).contains("online", "apiDisabled");
        assertThat(home().unknown().names()).contains("apiDisabled", "online");

        sonos.status(1, new PlayerStatus(Known.of(false), Known.unknown()));

        assertThat(unknown()).contains("apiDisabled").doesNotContain("online");
    }

    @Test
    void aStatusBuiltWithAValueAndNotSaidIsUnknownForTheRoomAndTheHousehold() {
        sonos.status(1, new PlayerStatus(new Known<>(false, false), new Known<>(false, true)));

        assertThat(room(ROOM_1).online()).isFalse();
        assertThat(unknown()).contains("online", "apiDisabled");
        assertThat(home().unknown().names()).contains("apiDisabled", "online");
    }

    @Test
    void aSleepingSpeakerKeepsNothingSoNothingOfItIsSaidToBeEmpty() {
        assertThat(RoomState.asleep("R").unknown().names()).containsExactly("apiDisabled", "art",
            "favourite", "fixedVolume", "item", "muted", "playback", "source", "streamTitle", "track", "volume");
    }

    private static Favourite favourite(String id, String title) {
        return new Favourite(id, title, FavouriteType.INSTANT_PLAY, STATION, "", "", "", null);
    }

    @Test
    void aStatusThatDoesNotSayThePlayerCannotBeHeardTakesNothingItHasSaid() {
        sonos.report(1, sound());

        sonos.status(1, PlayerStatus.UNCONTACTED);
        sonos.statusChanged(1);
        assertThat(unknown()).doesNotContain("volume", "muted", "fixedVolume");

        sonos.statusOf(1, true, false);
        sonos.statusChanged(1);
        assertThat(unknown()).doesNotContain("volume", "muted", "fixedVolume");
    }

    @Test
    void beforeTheFavouritesAreReadWhatMatchedNothingIsNotKnown() {
        assertThat(home().unknown().names()).contains("unresolved");

        states.favouritesLoaded(List.of());

        assertThat(home().unknown().names()).doesNotContain("unresolved");
    }

    @Test
    void aStationListedByAFavouriteIsNotStoodByOnceTheFavouritesMayHaveChanged() {
        states.favouritesLoaded(List.of(new Favourite("FV:2/1", "Invented Radio", FavouriteType.INSTANT_PLAY, STATION,
            "", "", "", null)));
        sonos.report(1, playing(STATION, SourceKind.RADIO, ""));
        assertThat(unknown()).doesNotContain("favourite");

        sonos.favouritesLost();

        assertThat(unknown()).contains("favourite");
        assertThat(room(ROOM_1).favourite()).isEqualTo("invented_radio");
    }

    @Test
    void aListReadWhileTheFavouritesWereLostIsShownEvenIfTheNextReadFails() {
        sonos.report(1, playing(STATION, SourceKind.RADIO, ""));
        List<CallResult<List<Favourite>>> answers = new ArrayList<>(List.of(
            new CallResult.Ok<>(List.of(new Favourite("FV:2/1", "Invented Radio", FavouriteType.INSTANT_PLAY, STATION,
                "", "", "", null))),
            new CallResult.TimedOut<>(Step.BROWSE)));
        AtomicReference<FavouritesCache> cache = new AtomicReference<>();
        cache.set(new FavouritesCache(Runnable::run, deadline -> {
            if (answers.size() == 2) {
                // lost while the first read is under way, which asks for another
                states.favouritesLost();
                cache.get().request();
            }
            return answers.removeFirst();
        }, () -> 0L, Duration.ofSeconds(5), () -> states.favourites()
            .reading(() -> true, () -> 0L, since -> true)));

        cache.get().request();

        assertThat(answers).isEmpty();
        assertThat(room(ROOM_1).favourite()).isEqualTo("invented_radio");
        assertThat(unknown()).contains("favourite");
    }

    /** Followed another in between, what it is loaded with next is not its first word. */
    @Test
    void whatAPlayerLoadsAfterFollowingAnotherWasNotFoundLoaded() {
        states.favouritesLoaded(List.of());
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE, null));
        sonos.report(1, playing("x-rincon:" + FakeIds.PLAYER_2, SourceKind.MEMBER, null));

        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).isEmpty();
    }

    /** A room on a relay's address is on the favourite's own, so what is sent there changes what it says at once. */
    @Test
    void aSendOfAFavouritesOwnAddressIsSaidAtOnceOfTheRoomPlayingItThroughTheRelay() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning")));
        sonos.report(1, sound());
        sonos.report(1, playing("", SourceKind.NONE, null));
        sonos.report(1, playing("x-rincon-mp3radio://192.0.2.5:8791/radio/" + FavouriteIds.of("FV:1")
            + "-0123456789abcdef", SourceKind.RADIO, null));
        assertThat(unknown()).doesNotContain("streamTitle");

        states.sending(STATION, "Morning");

        assertThat(unknown()).contains("streamTitle");
    }
}
