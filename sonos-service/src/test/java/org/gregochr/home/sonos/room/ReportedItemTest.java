package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A room reports the music item it is loaded with, whichever app started it (docs/STEP-12.md section 4). */
class ReportedItemTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));
    private static final String QUEUE = "x-rincon-queue:RINCON_00000000000101400#0";
    private static final String ALBUM = "x-rincon-cpcontainer:1004206calbum%3a1234567890?sid=204&flags=1&sn=1";
    private static final ItemValue ITEM = new ItemValue("apple-music", "album", "1234567890");

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;

    @BeforeEach
    void start() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        sonos.publish(Topologies.grouped(1, 1, 2));
    }

    private static PlayerReport loaded(TransportState transport, String uri, String enqueuedUri) {
        return new PlayerReport(transport, uri, null, null, null, null, TrackState.ABSENT, null, null, null, null,
            enqueuedUri);
    }

    private static PlayerReport playing(String uri, String trackUri, String enqueuedUri) {
        return new PlayerReport(TransportState.PLAYING, uri, null, null, null, trackUri, TrackState.ABSENT, null,
            null, null, null, enqueuedUri);
    }

    private RoomState room(ResourceId id) {
        return (RoomState) sink.latest().get(id);
    }

    @Test
    void aQueueFilledFromAnItemNamesItInEveryRoomOfTheGroupWhateverTheTransportDoes() {
        sonos.report(1, loaded(TransportState.PLAYING, QUEUE, ALBUM));

        assertThat(room(ROOM_1).item()).isEqualTo(ITEM);
        assertThat(room(ROOM_2).item()).isEqualTo(ITEM);

        sonos.report(1, loaded(TransportState.STOPPED, null, null));

        assertThat(room(ROOM_1).item()).isEqualTo(ITEM);
    }

    @Test
    void somethingElseLoadedIsNoItemAndNeitherIsAnEmptiedQueue() {
        sonos.report(1, loaded(TransportState.PLAYING, QUEUE, ALBUM));
        sonos.report(1, loaded(TransportState.PLAYING, "x-rincon-mp3radio:station", null));
        assertThat(room(ROOM_1).item()).isNull();

        sonos.report(1, loaded(TransportState.PLAYING, QUEUE, ""));
        assertThat(room(ROOM_1).item()).isNull();
    }

    @Test
    void aQueueNothingHasSaidTheSourceOfIsNoItem() {
        sonos.report(1, loaded(TransportState.PLAYING, QUEUE, null));

        assertThat(room(ROOM_1).item()).isNull();
    }

    /** The forms of probe 12.0: the current track's address is not what names the item. */
    @ParameterizedTest
    @ValueSource(strings = {
        "x-sonos-" + "http:song%3a2222222222.mp4?sid=204&flags=8232&sn=1",
        "x-sonosapi-hls-static:song%3a2222222222?sid=204&flags=8232&sn=1"})
    void theCurrentTracksAddressNeverNamesTheItem(String track) {
        sonos.report(1, playing(QUEUE, track, null));
        assertThat(room(ROOM_1).item()).isNull();

        sonos.report(1, playing(QUEUE, track, ALBUM));
        assertThat(room(ROOM_1).item()).isEqualTo(ITEM);
    }

    @Test
    void aPlaylistStartedFromThePersonsOwnLibraryIsNoItem() {
        sonos.report(1, loaded(TransportState.PLAYING, QUEUE, ALBUM));

        sonos.report(1, loaded(TransportState.PLAYING, QUEUE,
            "x-rincon-cpcontainer:00060000libraryplaylist%3ap.0000000000?sid=204&flags=0&sn=1"));

        assertThat(room(ROOM_1).item()).isNull();
    }

    @Test
    void theStateHoldsNothingElseOfTheAddressAndItsToStringNoId() {
        sonos.report(1, loaded(TransportState.PLAYING, QUEUE, ALBUM));

        assertThat(room(ROOM_1).item().toString()).isEqualTo("ItemValue[apple-music:album]");
        assertThat(room(ROOM_1).toString()).doesNotContain("1234567890").doesNotContain("sn=")
            .doesNotContain("x-rincon");
    }

    @Test
    void aFavouriteOfTheSameAddressIsStillNamedBesideTheItem() {
        states.favouritesLoaded(List.of(new Favourite("FV:2/1", "Favourite 1", FavouriteType.SHORTCUT, ALBUM,
            "<DIDL/>", "object.container.album.musicAlbum")));

        sonos.report(1, loaded(TransportState.PLAYING, QUEUE, ALBUM));

        assertThat(room(ROOM_1).favourite()).isEqualTo("favourite_1");
        assertThat(room(ROOM_1).item()).isEqualTo(ITEM);
    }
}
