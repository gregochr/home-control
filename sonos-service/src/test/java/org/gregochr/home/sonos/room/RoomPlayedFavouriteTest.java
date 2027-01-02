package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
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

/** What this service's own play of a favourite lets a room say, and what it does not. */
class RoomPlayedFavouriteTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final String STATION = "x-rincon-mp3radio://radio.invalid/one";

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

    /** A queue's or a short link's play may leave the speaker on another address than was noted before the send. */
    @Test
    void anAddressAPlayWasAnsweredWithWasSentSoIsNotFoundLoaded() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning")));
        sonos.report(1, sound());

        states.playedFavourite(FakeIds.player(1), "morning", STATION);
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(unknown()).doesNotContain("streamTitle");
    }

    @Test
    void anOwnPlayDoesNotNameAnotherFavouriteListedAtItsAddressWhileTheListIsUnheard() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning")));
        sonos.report(1, sound());
        states.playedFavourite(FakeIds.player(1), "evening", STATION);
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        sonos.favouritesLost();

        assertThat(unknown()).contains("favourite");
        assertThat(room(ROOM_1).favourite()).isEqualTo("morning");
    }

    /** What this service played itself it can name, whatever may have happened to the list since. */
    @Test
    void anOwnPlayStillNamesItsFavouriteWhileTheListIsUnheard() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning")));
        sonos.report(1, sound());
        states.playedFavourite(FakeIds.player(1), "morning", STATION);
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        sonos.favouritesLost();

        assertThat(unknown()).doesNotContain("favourite");
        assertThat(room(ROOM_1).favourite()).isEqualTo("morning");
    }

    /** The play was of that favourite, but the room has since loaded it from somewhere else. */
    @Test
    void anEarlierPlayDoesNotNameWhatIsLoadedNowWhileTheListIsUnheard() {
        states.favouritesLoaded(List.of(favourite("FV:1", "Morning")));
        sonos.report(1, sound());
        states.playedFavourite(FakeIds.player(1), "morning", "x-test:elsewhere");
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        sonos.favouritesLost();

        assertThat(unknown()).contains("favourite");
    }

    @Test
    void anOwnPlayOfAnAddressTheListDoesNotHaveNamesNoFavourite() {
        states.favouritesLoaded(List.of());
        sonos.report(1, sound());

        states.playedFavourite(FakeIds.player(1), "evening", STATION);
        sonos.report(1, playing(STATION, SourceKind.RADIO, null));

        assertThat(room(ROOM_1).favourite()).isNull();
        assertThat(unknown()).doesNotContain("favourite");
    }

    private RoomState room(ResourceId id) {
        return (RoomState) sink.latest().get(id);
    }

    private List<String> unknown() {
        return room(ROOM_1).unknown().names();
    }

    private static PlayerReport playing(String uri, SourceKind source, String enqueued) {
        return new PlayerReport(TransportState.PLAYING, uri, source, "", null, null, TrackState.CLEARED, null, null,
            null, null, enqueued);
    }

    private static PlayerReport sound() {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, 20, false, false);
    }

    private static Favourite favourite(String id, String title) {
        return new Favourite(id, title, FavouriteType.INSTANT_PLAY, STATION, "", "", "", null);
    }
}
