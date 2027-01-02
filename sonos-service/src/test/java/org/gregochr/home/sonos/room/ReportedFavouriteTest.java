package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import java.util.Set;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.upnp.BrowseParser;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A room reports the favourite it is loaded with, whoever started it: the browse says {@code flags=8292} and the
 * speaker reports {@code flags=40} for the same station. The favourite and the reports come from saved responses
 * run through the real parsers.
 */
class ReportedFavouriteTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final String QUEUE = "x-rincon-queue:RINCON_00000000000101400#0";
    private static final String STATION = "x-sonosapi-stream:s12345?sid=279&flags=8292&sn=1";

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;
    private Favourite radioOne;

    @BeforeEach
    void start() throws Exception {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        sonos.publish(Topologies.of(1, 1));
        radioOne = BrowseParser.parse(Map.of("Result", Fixtures.text("browse/favourite-flags-8292.xml"),
            "NumberReturned", "1", "TotalMatches", "1")).favourites().get(0);
        states.favouritesLoaded(List.of(radioOne));
    }

    private PlayerReport event(String name) throws Exception {
        return new LastChangeParser(new TransportStates()).parse(Fixtures.text("lastchange/" + name + ".xml"));
    }

    private static PlayerReport loaded(String uri, String enqueuedUri) {
        return new PlayerReport(TransportState.PLAYING, uri, null, null, null, null, TrackState.ABSENT, null, null,
            null, null, enqueuedUri);
    }

    private static Favourite favourite(String id, String title, String uri) {
        return new Favourite(id, title, FavouriteType.INSTANT_PLAY, uri, "<DIDL/>",
            "object.item.audioItem.audioBroadcast");
    }

    private String favourite() {
        return ((RoomState) sink.latest().get(ROOM_1)).favourite();
    }

    @Test
    void theSavedResponsesShowTheDifferenceTheRuleHasToBridge() throws Exception {
        assertThat(radioOne.uri()).isEqualTo(STATION).contains("&flags=8292&");
        assertThat(event("avtransport-radio-flags-40").avTransportUri())
            .isEqualTo("x-sonosapi-stream:s12345?sid=279&flags=40&sn=1");
    }

    @Test
    void aFavouriteTheSonosAppStartedIsNamedWhateverTheSpeakerDidToTheFlags() throws Exception {
        sonos.report(1, event("avtransport-radio-flags-40"));

        assertThat(favourite()).isEqualTo("favourite_1");
    }

    @Test
    void aFullReadOfTheSameStationNamesTheFavouriteToo() throws Exception {
        try (CallsHarness harness = new CallsHarness()) {
            harness.speaker().answer("GetMediaInfo", Fixtures.text("soap/media-info-radio-flags-40.xml"));
            CallResult<PlayerReport> read = harness.calls().mediaInfo(CallsHarness.PLAYER, harness.later());

            sonos.report(1, ((CallResult.Ok<PlayerReport>) read).value());
        }

        assertThat(favourite()).isEqualTo("favourite_1");
    }

    @Test
    void aDifferentStationIsNotTheFavourite() {
        sonos.report(1, loaded("x-sonosapi-stream:s99999?sid=279&flags=40&sn=1", null));

        assertThat(favourite()).isNull();
    }

    @Test
    void theServicesOwnPlayIsNamedWhetherTheEventComesBeforeOrAfterTheMark() throws Exception {
        states.playedFavourite(FakeIds.player(1), "favourite_1", radioOne.uri());
        sonos.report(1, event("avtransport-radio-flags-40"));
        assertThat(favourite()).isEqualTo("favourite_1");

        sonos.report(1, loaded("x-sonosapi-stream:s99999?sid=279&flags=40&sn=1", null));
        assertThat(favourite()).isNull();

        sonos.report(1, event("avtransport-radio-flags-40"));
        states.playedFavourite(FakeIds.player(1), "favourite_1", radioOne.uri());
        assertThat(favourite()).isEqualTo("favourite_1");
    }

    @Test
    void aMarkAfterTheEventNamesTheFavouriteAtOnce() throws Exception {
        sonos.report(1, event("avtransport-radio-flags-40"));
        states.favouritesLoaded(List.of());
        assertThat(favourite()).isNull();
        states.favouritesLoaded(List.of(radioOne));
        states.playedFavourite(FakeIds.player(1), "favourite_1", radioOne.uri());

        assertThat(favourite()).isEqualTo("favourite_1");
    }

    @Test
    void twoFavouritesForOneStationAreNamedOnlyByTheServicesOwnPlay() throws Exception {
        Favourite radioTwo = favourite("FV:2/2", "Favourite 2", radioOne.uri());
        states.favouritesLoaded(List.of(radioOne, radioTwo));

        sonos.report(1, event("avtransport-radio-flags-40"));
        assertThat(favourite()).isNull();

        states.playedFavourite(FakeIds.player(1), "favourite_2", radioTwo.uri());
        assertThat(favourite()).isEqualTo("favourite_2");

        states.playedFavourite(FakeIds.player(1), "favourite_1", radioOne.uri());
        assertThat(favourite()).isEqualTo("favourite_1");
    }

    @Test
    void aMarkOfAnotherStationNeverDecidesBetweenTwoFavouritesOfThisOne() throws Exception {
        Favourite second = favourite("FV:2/2", "Favourite 2", radioOne.uri());
        states.favouritesLoaded(List.of(radioOne, second));
        states.playedFavourite(FakeIds.player(1), "favourite_1", "x-sonosapi-stream:s99999?sid=279&flags=8292&sn=1");

        sonos.report(1, event("avtransport-radio-flags-40"));

        assertThat(favourite()).isNull();
    }

    @Test
    void aStreamMarkLeavesTheSingleMatchingFavouriteNamed() throws Exception {
        states.playedStream(FakeIds.player(1), "Stream A", radioOne.uri());

        sonos.report(1, event("avtransport-radio-flags-40"));

        assertThat(favourite()).isEqualTo("favourite_1");
    }

    @Test
    void aFavouriteWithoutAKeyIsNeverReported() throws Exception {
        states.favouritesLoaded(List.of(favourite("FV:2/3", "!!!", radioOne.uri())));

        sonos.report(1, event("avtransport-radio-flags-40"));

        assertThat(favourite()).isNull();
    }

    @Test
    void aRenamedFavouriteIsReportedUnderItsNewKeyAndADeletedOneNotAtAll() throws Exception {
        states.playedFavourite(FakeIds.player(1), "favourite_1", radioOne.uri());
        sonos.report(1, event("avtransport-radio-flags-40"));

        states.favouritesLoaded(List.of(favourite(radioOne.id(), "Favourite 7", radioOne.uri())));
        assertThat(favourite()).isEqualTo("favourite_7");

        states.favouritesLoaded(List.of());
        assertThat(favourite()).isNull();
    }

    @Test
    void aQueuedFavouriteIsNamedWhileItsSourceIsTheQueuedOneAndNotAfterAnotherQueuePlay() {
        states.playedFavourite(FakeIds.player(1), "favourite_1", radioOne.uri());

        sonos.report(1, loaded(QUEUE, "x-sonosapi-stream:s12345?sid=279&flags=40&sn=1"));
        assertThat(favourite()).isEqualTo("favourite_1");

        sonos.report(1, loaded(QUEUE, "x-rincon-cpcontainer:album-1"));
        assertThat(favourite()).isNull();
    }

    @Test
    void aQueueWhoseSourceIsNotKnownNamesNoFavourite() {
        states.playedFavourite(FakeIds.player(1), "favourite_1", radioOne.uri());

        sonos.report(1, loaded(QUEUE, null));

        assertThat(favourite()).isNull();
    }

    @Test
    void theSourceOfAQueueIsKeptUntilTheNextEventSaysOtherwise() {
        sonos.report(1, loaded(QUEUE, "x-sonosapi-stream:s12345?sid=279&flags=40&sn=1"));
        sonos.report(1, new PlayerReport(TransportState.PAUSED, null, null, null, null, null,
            TrackState.ABSENT, null, null, null));

        assertThat(favourite()).isEqualTo("favourite_1");
    }

    @Test
    void theEnqueuedUriOfAnEventIsReadFromItsLastChangeAndAnEmptyOneStaysEmpty() throws Exception {
        LastChangeParser parser = new LastChangeParser(new TransportStates());

        assertThat(parser.parse("<Event><InstanceID val='0'><EnqueuedTransportURI val='x-sonosapi-stream:s1?sid=1'/>"
            + "</InstanceID></Event>").enqueuedUri()).isEqualTo("x-sonosapi-stream:s1?sid=1");
        assertThat(parser.parse("<Event><InstanceID val='0'><EnqueuedTransportURI val=''/></InstanceID></Event>")
            .enqueuedUri()).isEmpty();
        assertThat(parser.parse("<Event><InstanceID val='0'><TransportState val='PLAYING'/></InstanceID></Event>")
            .enqueuedUri()).isNull();
    }

    private static final String CONTAINER = "x-rincon-cpcontainer:album-1";

    private static Favourite containerWithoutRes(String itemId) {
        return new Favourite("FV:2/5", "Favourite 5", FavouriteType.INSTANT_PLAY, null, "<DIDL/>",
            "object.container.playlistContainer", itemId);
    }

    @Test
    void aFavouriteWithNoResIsNamedByTheAddressTheServiceQueuesItUnder() {
        states.favouritesLoaded(List.of(containerWithoutRes("album-1")));
        states.playedFavourite(FakeIds.player(1), "favourite_5", CONTAINER);

        sonos.report(1, loaded(QUEUE, CONTAINER));

        assertThat(favourite()).isEqualTo("favourite_5");
    }

    @Test
    void aFavouriteWithNoResThatTheSonosAppStartedIsNamedToo() {
        states.favouritesLoaded(List.of(containerWithoutRes("album-1")));

        sonos.report(1, loaded(QUEUE, CONTAINER));
        assertThat(favourite()).isEqualTo("favourite_5");

        sonos.report(1, loaded(QUEUE, "x-rincon-cpcontainer:album-2"));
        assertThat(favourite()).isNull();
    }

    @Test
    void aFavouriteWithNothingToPlayIsNeverACandidateEvenForABlankSource() {
        states.favouritesLoaded(List.of(containerWithoutRes(null), favourite("FV:2/6", "Favourite 6", "")));

        sonos.report(1, loaded(QUEUE, ""));
        assertThat(favourite()).isNull();
        sonos.report(1, loaded("", null));
        assertThat(favourite()).isNull();
    }

    @Test
    void aClearedQueueSourceStopsNamingTheFavouriteAndAnEventWithoutItKeepsTheSource() {
        sonos.report(1, loaded(QUEUE, "x-sonosapi-stream:s12345?sid=279&flags=40&sn=1"));
        assertThat(favourite()).isEqualTo("favourite_1");

        sonos.report(1, new PlayerReport(TransportState.PAUSED, null, null, null, null, null, TrackState.ABSENT,
            null, null, null));
        assertThat(favourite()).isEqualTo("favourite_1");

        sonos.report(1, loaded(QUEUE, ""));
        assertThat(favourite()).isNull();

        sonos.report(1, loaded(QUEUE, "x-sonosapi-stream:s12345?sid=279&flags=40&sn=1"));
        assertThat(favourite()).isEqualTo("favourite_1");
    }
    @Test
    void aStreamMarkDoesNotVouchForAFavouriteTheListCanNoLongerTell() throws Exception {
        states.playedStream(FakeIds.player(1), "Stream A", radioOne.uri());
        sonos.report(1, event("avtransport-radio-flags-40"));

        states.lost(new Losses(Set.of(), false, true));

        assertThat(((RoomState) sink.latest().get(ROOM_1)).unknown().names()).contains("favourite");
    }
}
