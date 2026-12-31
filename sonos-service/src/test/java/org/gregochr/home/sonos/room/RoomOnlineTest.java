package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.ReportedOnlineAvailability;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Topology;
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
import org.junit.jupiter.params.provider.CsvSource;

/** The platform's {@code online} member (H5 D1): the speaker's vetoes folded in, read by the enqueue check. */
class RoomOnlineTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();

    @BeforeEach
    void start() {
        RoomStates states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
    }

    private RoomState room(ResourceId id) {
        return (RoomState) sink.latest().get(id);
    }

    @Test
    void aRoomWhoseSpeakerRefusesTheServiceReportsOfflineAndKeepsTheFlagAsADiagnostic() {
        sonos.publish(Topologies.of(1, 1, 2));
        sonos.statusOf(1, true, true);

        sonos.statusChanged(1);

        assertThat(room(ROOM_1).online()).isFalse();
        assertThat(room(ROOM_1).apiDisabled()).isTrue();
        assertThat(room(ROOM_2).online()).isTrue();
    }

    @Test
    void theAvailabilityCheckAndTheReportedOnlineAgreeForEveryStatusOfTheSpeaker() {
        ReportedOnlineAvailability availability = new ReportedOnlineAvailability();
        sonos.publish(Topologies.of(1, 1));
        boolean[][] statuses = {{true, false}, {true, true}, {false, false}, {false, true}};

        for (boolean[] status : statuses) {
            sonos.statusOf(1, status[0], status[1]);
            sonos.statusChanged(1);
            RoomState state = room(ROOM_1);
            assertThat(availability.offline(ROOM_1, new ResourceState(state, null, null, null)))
                .as("online=%s apiDisabled=%s", status[0], status[1]).isEqualTo(!state.online());
            assertThat(state.online()).isEqualTo(status[0] && !status[1]);
        }
    }

    @Test
    void aHouseholdWithOnePlayerRefusingTheServiceIsStillOnlineWhileAnotherIsUsable() {
        sonos.publish(Topologies.of(1, 1, 2));
        sonos.statusOf(2, true, true);

        sonos.statusChanged(2);

        HomeState home = (HomeState) sink.latest().get(SonosKinds.HOME);
        assertThat(home.online()).isTrue();
        assertThat(home.apiDisabled()).isTrue();
    }

    @Test
    void aHouseholdWhoseEveryPlayerRefusesTheServiceIsOffline() {
        sonos.publish(Topologies.of(1, 1, 2));
        sonos.statusOf(1, true, true);
        sonos.statusOf(2, true, true);

        sonos.statusChanged(1);
        sonos.statusChanged(2);

        HomeState home = (HomeState) sink.latest().get(SonosKinds.HOME);
        assertThat(home.online()).isFalse();
        assertThat(home.apiDisabled()).isTrue();
    }

    @Test
    void aRoomThatLeadsItselfIsReadOnceForAReportSoItsMembersAgreeWithItsOnline() {
        sonos.publish(Topologies.of(1, 1));
        sonos.statusAfterOneRead(1, false, false);

        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-rincon-queue:" + FakeIds.PLAYER_1 + "#0",
            SourceKind.QUEUE, "", null, null, TrackState.CLEARED, null, null, null));

        assertThat(room(ROOM_1).online()).isTrue();
        assertThat(room(ROOM_1).playback()).isEqualTo("PLAYING");
        assertThat(room(ROOM_1).unknown().names()).doesNotContain("playback", "source");
    }

    @ParameterizedTest
    @CsvSource({"true,false", "true,true", "false,false", "false,true"})
    void theHouseholdIsOnlineExactlyWhenSomePlayerIsUsableAndKeepsTheRefusalAsADiagnostic(boolean anyUsable,
            boolean anyRefuses) {
        String chosen = HouseholdIds.hashed(FakeIds.HOUSEHOLD_1);
        HouseholdStatus household = new HouseholdStatus(Discovery.SEED, HouseholdChoice.CHOSEN, List.of(chosen),
            chosen, 2, false, false);

        List<PlayerStatus> players = List.of(new PlayerStatus(anyUsable, false),
            new PlayerStatus(anyUsable, anyRefuses));
        HomeState home = StateProjector.home(Catalogue.EMPTY, household, players, "off", true, false);

        assertThat(home.online()).isEqualTo(anyUsable);
        assertThat(home.apiDisabled()).isEqualTo(anyRefuses);
    }

    @Test
    void theStatusResourceIsHouseholdHomeAndARoomNamedHomeIsARoomBesideIt() {
        Topology numbered = Topologies.of(1, 1);
        Player home = new Player(FakeIds.player(2), "Home",
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 1400), 1);
        sonos.publish(new Topology(List.of(numbered.players().get(0), home), List.of(
            numbered.groups().get(0), new Group(home.id(), List.of(home.id()))), List.of(), List.of(), 1));

        ResourceId roomHome = SonosKinds.room(ResourceKey.of("home"));
        assertThat(sink.registered()).contains(SonosKinds.HOME, roomHome);
        assertThat(SonosKinds.HOME.path()).isEqualTo("household/home");
        assertThat(roomHome.path()).isEqualTo("rooms/home");
        assertThat(sink.latest().get(SonosKinds.HOME)).isInstanceOf(HomeState.class);
        assertThat(sink.latest().get(roomHome)).isInstanceOf(RoomState.class);
    }
}
