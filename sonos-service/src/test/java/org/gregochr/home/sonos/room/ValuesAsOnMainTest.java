package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The rule for values (ADR-0045): every member shows what it showed before {@code unknown} existed. The literals were
 * taken by running these sequences on the service as it was then; beside each is what is now named unknown.
 */
class ValuesAsOnMainTest {

    private static final String STATION = "x-rincon-mp3radio://radio.invalid/one";
    private static final String QUEUE = "x-rincon-queue:" + FakeIds.PLAYER_1 + "#0";

    private static final String[] WHAT_PLAYS = {"art", "favourite", "item", "playback", "source", "streamTitle",
        "track"};
    private static final String[] EVERYTHING_HEARD = {"art", "favourite", "fixedVolume", "item", "muted",
        "playback", "source", "streamTitle", "track", "volume"};

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;

    @BeforeEach
    void start() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        states.favouritesLoaded(List.of());
    }

    private RoomState room(int number) {
        return (RoomState) sink.latest().get(SonosKinds.room(ResourceKey.of("room_" + number)));
    }

    /** A room's members as a client that does not read {@code unknown} has them. */
    private String shown(int number) {
        RoomState state = room(number);
        return String.join(" ", state.online() ? "online" : "offline", String.valueOf(state.apiDisabled()),
            state.coordinator(), state.members().toString(), state.playback(), String.valueOf(state.volume()),
            String.valueOf(state.muted()), String.valueOf(state.fixedVolume()),
            state.track() == null ? "null" : state.track().title(), state.source(), state.favourite(),
            state.item() == null ? "null" : "item", state.streamTitle(), state.art() == null ? "null" : "art");
    }

    private static PlayerReport playing(String uri, SourceKind source, String enqueued) {
        return new PlayerReport(TransportState.PLAYING, uri, source, "", null, null,
            new TrackState.Present(new Track("Invented Song", null, null)), null, null, null, null, enqueued);
    }

    private static PlayerReport following(int leader) {
        return new PlayerReport(TransportState.PLAYING, "x-rincon:" + FakeIds.player(leader).uuid(),
            SourceKind.MEMBER, "", null, null, TrackState.CLEARED, null, null, null, null, "");
    }

    private static PlayerReport sound(int volume) {
        return new PlayerReport(null, null, null, null, null, null, TrackState.ABSENT, volume, false, false);
    }

    private void twoRooms() {
        sonos.publish(Topologies.of(1, 1, 2));
        sonos.report(1, sound(20));
        sonos.report(2, sound(30));
        sonos.report(1, playing(STATION, SourceKind.RADIO, ""));
        sonos.report(2, playing("", SourceKind.NONE, ""));
    }

    private void joined() {
        twoRooms();
        sonos.publish(Topologies.grouped(2, 1, 2));
        sonos.report(2, following(1));
    }

    private void offline(int number) {
        sonos.statusOf(number, false, false);
        sonos.statusChanged(number);
    }

    @Test
    void aPlayingRoomAtTwentyGoesOffline() {
        twoRooms();

        offline(1);

        assertThat(shown(1)).isEqualTo("offline false room_1 [room_1] PLAYING 20 "
            + "false false Invented Song radio null null null null");
        assertThat(room(1).unknown().names()).containsExactly(EVERYTHING_HEARD);
    }

    @Test
    void aRoomStartsRefusing() {
        twoRooms();

        sonos.statusOf(1, true, true);
        sonos.statusChanged(1);

        assertThat(shown(1)).isEqualTo("offline true room_1 [room_1] PLAYING 20 false "
            + "false Invented Song radio null null null null");
        assertThat(room(1).unknown().names()).containsExactly(EVERYTHING_HEARD);
    }

    @Test
    void theCoordinatorOfAGroupGoesOffline() {
        joined();

        offline(1);

        assertThat(shown(2)).isEqualTo("online false room_1 [room_1, room_2] PLAYING "
            + "30 false false Invented Song radio null null null null");
        assertThat(room(2).unknown().names()).containsExactly(WHAT_PLAYS);
    }

    @Test
    void aRoomJoinsAPlayingGroupTopologyFirst() {
        twoRooms();

        sonos.publish(Topologies.grouped(2, 1, 2));

        assertThat(shown(2)).isEqualTo("online false room_1 [room_1, room_2] PLAYING "
            + "30 false false Invented Song radio null null null null");
        assertThat(room(2).unknown().names()).containsExactly(WHAT_PLAYS);
    }

    @Test
    void aRoomJoinsAPlayingGroupTransportFirst() {
        twoRooms();

        sonos.report(2, following(1));

        assertThat(shown(2)).isEqualTo("online false room_2 [room_2] PLAYING 30 false "
            + "false null other null null null null");
        assertThat(room(2).unknown().names()).containsExactly(WHAT_PLAYS);
    }

    @Test
    void aRoomLeavesAGroupTopologyFirst() {
        joined();

        sonos.publish(Topologies.of(3, 1, 2));

        assertThat(shown(2)).isEqualTo("online false room_2 [room_2] PLAYING 30 false "
            + "false null other null null null null");
        assertThat(room(2).unknown().names()).containsExactly(WHAT_PLAYS);
    }

    @Test
    void theCoordinatorJoinsElsewhereTransportFirst() {
        joined();

        sonos.report(1, following(3));

        assertThat(shown(2)).isEqualTo("online false room_1 [room_1, room_2] PLAYING "
            + "30 false false null other null null null null");
        assertThat(room(2).unknown().names()).containsExactly(WHAT_PLAYS);
    }

    @Test
    void anEventIsLostWhileAQueuePlays() {
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, sound(20));
        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, STATION));

        sonos.lost(1, EventService.AV_TRANSPORT);
        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, null));

        assertThat(shown(1)).isEqualTo("online false room_1 [room_1] PLAYING 20 false "
            + "false Invented Song queue null null null null");
        assertThat(room(1).unknown().names()).containsExactly(WHAT_PLAYS);
    }

    @Test
    void aRoomThatLeftTheHouseholdComesBack() {
        twoRooms();

        sonos.publish(Topologies.of(2, 1));
        sonos.publish(Topologies.of(3, 1, 2));

        assertThat(shown(2)).isEqualTo("online false room_2 [room_2] PLAYING 30 false "
            + "false Invented Song none null null null null");
        assertThat(room(2).unknown().names()).containsExactly(EVERYTHING_HEARD);
    }

    private static final Favourite RADIO = new Favourite("FV:2/1", "Invented Radio", FavouriteType.INSTANT_PLAY,
        STATION, "", "", "", null);

    /** The household's members as a client that does not read {@code unknown} has them. */
    private String household() {
        HomeState home = (HomeState) sink.latest().get(SonosKinds.HOME);
        return String.join(" ", String.valueOf(home.id()), home.online() ? "online" : "offline",
            String.valueOf(home.playersFound()), home.discovery(), String.valueOf(home.apiDisabled()),
            String.valueOf(home.eventsSilent()), home.unresolved().toString(), home.relay());
    }

    private List<String> homeUnknown() {
        return ((HomeState) sink.latest().get(SonosKinds.HOME)).unknown().names();
    }

    @Test
    void aQueueFilledFromAFavourite() {
        states.favouritesLoaded(List.of(RADIO));
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, sound(20));

        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, STATION));

        assertThat(shown(1)).isEqualTo("online false room_1 [room_1] PLAYING 20 false false Invented Song queue "
            + "invented_radio null null null");
        assertThat(room(1).unknown().names()).isEmpty();
    }

    @Test
    void aStreamThisServiceStartedWithItsTitleGoesOfflineAndComesBack() {
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, sound(20));
        states.playedStream(FakeIds.player(1), "Invented Title", STATION);
        sonos.report(1, playing(STATION, SourceKind.RADIO, ""));
        assertThat(shown(1)).isEqualTo("online false room_1 [room_1] PLAYING 20 false false Invented Song radio "
            + "null null Invented Title null");

        offline(1);
        assertThat(shown(1)).isEqualTo("offline false room_1 [room_1] PLAYING 20 false false Invented Song radio "
            + "null null Invented Title null");
        assertThat(room(1).unknown().names()).containsExactly(EVERYTHING_HEARD);

        sonos.statusOf(1, true, false);
        sonos.statusChanged(1);
        assertThat(shown(1)).isEqualTo("online false room_1 [room_1] PLAYING 20 false false Invented Song radio "
            + "null null Invented Title null");
        assertThat(room(1).unknown().names()).containsExactly(EVERYTHING_HEARD);
    }

    @Test
    void aSpeakerFallsAsleep() {
        twoRooms();
        Topology one = Topologies.of(2, 1);

        sonos.publish(new Topology(one.players(), one.groups(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 2));

        assertThat(shown(2)).isEqualTo("offline false null [] null null null null null null null null null null");
        assertThat(room(2).unknown().names()).containsExactly("apiDisabled", "art",
            "favourite", "fixedVolume", "item", "muted",
            "playback", "source", "streamTitle", "track", "volume");
    }

    @Test
    void aChangeOfGroupingAndOfTheFavouritesMayHaveBeenMissed() {
        states.favouritesLoaded(List.of(RADIO));
        joined();

        sonos.topologyLost(Long.MAX_VALUE);
        sonos.favouritesLost();

        assertThat(shown(2)).isEqualTo("online false room_1 [room_1, room_2] PLAYING 30 false false Invented Song "
            + "radio invented_radio null null null");
        assertThat(household()).isEqualTo("null online 0 ssdp false false [] off");
        assertThat(room(2).unknown().names()).containsExactly("art", "coordinator",
            "favourite", "item", "members", "playback",
            "source", "streamTitle", "track");
        assertThat(homeUnknown()).containsExactly("id", "playersFound", "relay",
            "unresolved");
    }

    @Test
    void theHouseholdWithARoomOfflineAndOneRefusing() {
        twoRooms();
        assertThat(household()).isEqualTo("null online 0 ssdp false false [] off");

        offline(1);
        assertThat(household()).isEqualTo("null online 0 ssdp false false [] off");

        sonos.statusOf(2, true, true);
        sonos.statusChanged(2);
        assertThat(household()).isEqualTo("null offline 0 ssdp true false [] off");
        assertThat(homeUnknown()).containsExactly("id", "relay");
    }

    @Test
    void aTransportReportBeforeTheFavouritesListIsRead() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, sound(20));

        sonos.report(1, playing(STATION, SourceKind.RADIO, ""));
        assertThat(shown(1)).isEqualTo("online false room_1 [room_1] PLAYING 20 false false "
            + "Invented Song radio null null null null");
        assertThat(room(1).unknown().names()).containsExactly("favourite", "streamTitle");

        states.favouritesLoaded(List.of(RADIO));
        assertThat(shown(1)).isEqualTo("online false room_1 [room_1] PLAYING 20 false false "
            + "Invented Song radio invented_radio null null null");
        assertThat(room(1).unknown().names())
            .as("a station that was on before this run").containsExactly("streamTitle");
    }

    @Test
    void twoFavouritesAtOneAddress() {
        states.favouritesLoaded(List.of(RADIO, new Favourite("FV:2/2", "Invented Again", FavouriteType.INSTANT_PLAY,
            STATION, "", "", "", null)));
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, sound(20));

        sonos.report(1, playing(STATION, SourceKind.RADIO, ""));

        assertThat(shown(1)).isEqualTo("online false room_1 [room_1] PLAYING 20 false false "
            + "Invented Song radio null null null null");
        assertThat(room(1).unknown().names()).containsExactly("favourite", "streamTitle");
    }

    @Test
    void aStreamFromBeforeARestartHandedToAnotherCoordinator() {
        joined();

        sonos.publish(Topologies.grouped(3, 2, 1));
        sonos.report(2, playing(STATION, SourceKind.RADIO, ""));
        sonos.report(1, following(2));

        assertThat(shown(1)).isEqualTo("online false room_2 [room_1, room_2] PLAYING 20 false false "
            + "Invented Song radio null null null null");
        assertThat(shown(2)).isEqualTo("online false room_2 [room_1, room_2] PLAYING 30 false false "
            + "Invented Song radio null null null null");
        assertThat(room(2).unknown().names()).containsExactly("streamTitle");
    }

    @Test
    void anEventIsLostWhileAQueueFilledFromAFavouritePlays() {
        states.favouritesLoaded(List.of(RADIO));
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, sound(20));
        sonos.report(1, playing(QUEUE, SourceKind.QUEUE, STATION));

        sonos.lost(1, EventService.AV_TRANSPORT);

        assertThat(shown(1)).isEqualTo("online false room_1 [room_1] PLAYING 20 false false "
            + "Invented Song queue invented_radio null null null");
        assertThat(room(1).unknown().names()).containsExactly(WHAT_PLAYS);
    }
}
