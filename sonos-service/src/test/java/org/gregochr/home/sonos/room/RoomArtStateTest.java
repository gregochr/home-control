package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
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

/** The art id in a room's reported state: what it stands for, when it changes, and what it never shows. */
class RoomArtStateTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));
    private static final ArtIds IDS = new ArtIds("0123456789abcdef0123456789abcdef"
        .getBytes(StandardCharsets.US_ASCII));

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;

    @BeforeEach
    void start() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), new HouseholdLocks().stateLock(), IDS);
        sonos.addListener(states);
        states.start();
        sonos.publish(Topologies.grouped(1, 1, 2));
    }

    private RoomState room(ResourceId id) {
        return (RoomState) sink.latest().get(id);
    }

    private static PlayerReport playing(String uri, String metadata, TrackState track) {
        return new PlayerReport(TransportState.PLAYING, uri, SourceKind.RADIO, metadata, null, null, track, 25, false,
            false);
    }

    private static TrackState track(String art) {
        return new TrackState.Present(new Track("Title", "Artist", "Album"), art == null ? null : new ArtRef(art));
    }

    private static String id(String art) {
        return IDS.of(new ArtRef(art));
    }

    @Test
    void aRoomWithNoArtHasANullId() {
        sonos.report(1, playing("x-sonosapi-stream:1", null, track(null)));

        assertThat(room(ROOM_1).art()).isNull();
    }

    @Test
    void theIdIsTheKeyedIdOfTheTrackArtAndNeverTheReference() {
        sonos.report(1, playing("x-sonosapi-stream:1", null, track("/getaa?s=1&u=lounge")));

        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=1&u=lounge")).matches("[0-9a-f]{16}");
        assertThat(room(ROOM_1).toString()).doesNotContain("getaa").doesNotContain("lounge");
    }

    @Test
    void aMemberShowsItsCoordinatorsArt() {
        sonos.report(1, playing("x-sonosapi-stream:1", null, track("/getaa?s=1")));

        assertThat(room(ROOM_2).art()).isEqualTo(id("/getaa?s=1"));
    }

    @Test
    void newArtIsANewIdAndTheSameArtAgainIsTheSameState() {
        sonos.report(1, playing("x-sonosapi-stream:1", null, track("/getaa?s=1")));
        RoomState first = room(ROOM_1);

        sonos.report(1, playing("x-sonosapi-stream:1", null, track("/getaa?s=1")));
        assertThat(room(ROOM_1)).isEqualTo(first);

        sonos.report(1, playing("x-sonosapi-stream:1", null, track("/getaa?s=2")));
        assertThat(room(ROOM_1).art()).isNotEqualTo(first.art()).isEqualTo(id("/getaa?s=2"));
    }

    @Test
    void aReferenceThatBreaksTheShapeRulesGivesANullId() {
        sonos.report(1, playing("x-sonosapi-stream:1", null, track("/getaa?x/../y")));

        assertThat(room(ROOM_1).art()).isNull();
    }

    @Test
    void anAbsoluteReferenceThatBreaksTheShapeRulesGivesANullId() {
        sonos.report(1, playing("x-sonosapi-stream:1", null, track("https://192.0.2.7:1400/getaa?s=1")));

        assertThat(room(ROOM_1).art()).isNull();
    }

    @Test
    void whenTheTrackHasNoArtTheStationsArtIsUsed() {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, "<DIDL/>",
            null, null, track(null), 25, false, false, new ArtRef("/getaa?s=station"), null));

        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=station"));
    }

    @Test
    void theTrackArtWinsOverTheStationArt() {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, "<DIDL/>",
            null, null, track("/getaa?s=track"), 25, false, false, new ArtRef("/getaa?s=station"), null));

        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=track"));
    }

    @Test
    void whenTheTrackIsClearedTheStationArtIsUsedAgain() {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, "<DIDL/>",
            null, null, track("/getaa?s=track"), 25, false, false, new ArtRef("/getaa?s=station"), null));

        sonos.report(1, playing(null, null, TrackState.CLEARED));

        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=station"));
    }

    @Test
    void aStationsArtDoesNotOutliveTheStation() {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, "<DIDL/>",
            null, null, TrackState.ABSENT, 25, false, false, new ArtRef("/getaa?s=station"), null));
        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=station"));

        sonos.report(1, playing("x-sonosapi-stream:2", null, TrackState.ABSENT));

        assertThat(room(ROOM_1).art()).isNull();
    }

    @Test
    void aReportThatSaysTheMetadataIsEmptyClearsTheStationArtAndOneThatOmitsItKeepsIt() {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, "<DIDL/>",
            null, null, TrackState.ABSENT, 25, false, false, new ArtRef("/getaa?s=station"), null));
        sonos.report(1, new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 30, null, null));
        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=station"));

        sonos.report(1, new PlayerReport(null, null, null, "", null, null, TrackState.ABSENT, null, null, null, null,
            null));

        assertThat(room(ROOM_1).art()).isNull();
        assertThat(states.roomArt(ResourceKey.of("room_1")).orElseThrow().id()).isNull();
    }

    @Test
    void aStationsArtIsKeptByAReportWithNoUriAndByOneOfTheSameUriWithNoMetadata() {
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, "<DIDL/>",
            null, null, TrackState.ABSENT, 25, false, false, new ArtRef("/getaa?s=station"), null));

        sonos.report(1, new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 30, null, null));
        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=station"));

        sonos.report(1, playing("x-sonosapi-stream:1", null, TrackState.ABSENT));
        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=station"));
    }

    @Test
    void aReportThatSaysNothingAboutTheArtKeepsIt() {
        sonos.report(1, playing("x-sonosapi-stream:1", null, track("/getaa?s=1")));

        sonos.report(1, new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 30, null, null));

        assertThat(room(ROOM_1).art()).isEqualTo(id("/getaa?s=1"));
    }

    @Test
    void twoKeysGiveDifferentIdsForOneReference() {
        ArtIds other = new ArtIds("fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.US_ASCII));

        assertThat(other.of(new ArtRef("/getaa?s=1"))).isNotEqualTo(id("/getaa?s=1"));
    }

    @Test
    void theRoomArtViewCarriesTheIdTheReferenceAndTheCoordinatorFromOneRead() {
        sonos.report(1, playing("x-sonosapi-stream:1", null, track("/getaa?s=1")));

        RoomArtView view = states.roomArt(ResourceKey.of("room_2")).orElseThrow();

        assertThat(view.id()).isEqualTo(room(ROOM_2).art());
        assertThat(view.reference()).isEqualTo(new ArtRef("/getaa?s=1"));
        assertThat(view.coordinator()).isEqualTo(FakeIds.player(1));
        assertThat(view.topology()).isEqualTo(states.published().topology());
        assertThat(view.toString()).doesNotContain("getaa");
    }

    @Test
    void anUnknownRoomHasNoArtView() {
        assertThat(states.roomArt(ResourceKey.of("nowhere"))).isEmpty();
    }

    @Test
    void aFavouritesArtIdIsInTheCatalogueAndItsReferenceIsNot() {
        states.favouritesLoaded(List.of(new Favourite("FV:1", "Radio One",
            FavouriteType.INSTANT_PLAY, "x-test:fv", "<DIDL/>", "object.item", null,
            "/getaa?s=fav")));

        Catalogue.FavouriteEntry entry = states.catalogue().favourites().get(0);
        CatalogueBody.FavouriteBody body = states.catalogueBody().favourites().get(0);

        assertThat(entry.art()).isEqualTo(id("/getaa?s=fav")).isEqualTo(body.art());
        assertThat(body.toString()).doesNotContain("getaa");
        assertThat(entry.artRef()).isEqualTo(new ArtRef("/getaa?s=fav"));
    }

    @Test
    void aFavouriteWhoseReferenceBreaksTheRulesHasNoArt() {
        states.favouritesLoaded(List.of(new Favourite("FV:1", "Radio One",
            FavouriteType.INSTANT_PLAY, "x-test:fv", "<DIDL/>", "object.item", null,
            "http:" + "//lounge.example/getaa?s=fav")));

        assertThat(states.catalogue().favourites().get(0).art()).isNull();
        assertThat(states.catalogue().favourites().get(0).artRef()).isNull();
    }
}
