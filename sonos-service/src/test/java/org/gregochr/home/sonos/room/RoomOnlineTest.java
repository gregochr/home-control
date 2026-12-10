package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdIds;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingSink;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The platform's {@code online} member (H5 D1): every veto folded in, and the 503 reads the same source. */
class RoomOnlineTest {

    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final ResourceId ROOM_2 = SonosKinds.room(ResourceKey.of("room_2"));

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingSink sink = new RecordingSink();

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
        SonosAvailability availability = new SonosAvailability();
        sonos.publish(Topologies.of(1, 1));
        boolean[][] statuses = {{true, false}, {true, true}, {false, false}, {false, true}};

        for (boolean[] status : statuses) {
            sonos.statusOf(1, status[0], status[1]);
            sonos.statusChanged(1);
            RoomState state = room(ROOM_1);
            assertThat(availability.offline(ROOM_1, new ResourceState(state, null, null)))
                .as("online=%s apiDisabled=%s", status[0], status[1]).isEqualTo(!state.online());
            assertThat(state.online()).isEqualTo(status[0] && !status[1]);
        }
    }

    @Test
    void aHouseholdWithOnePlayerRefusingTheServiceIsOfflineWhileAnotherAnswers() {
        sonos.publish(Topologies.of(1, 1, 2));
        sonos.statusOf(2, true, true);

        sonos.statusChanged(2);

        HomeState home = (HomeState) sink.latest().get(SonosKinds.HOME);
        assertThat(home.online()).isFalse();
        assertThat(home.apiDisabled()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"true,false,true", "true,true,false", "false,false,false", "false,true,false"})
    void theHouseholdIsOnlineOnlyWhenAPlayerAnswersAndNoneRefusesTheService(boolean anyOnline, boolean anyRefuses,
            boolean expected) {
        String chosen = HouseholdIds.hashed(FakeIds.HOUSEHOLD_1);
        HouseholdStatus household = new HouseholdStatus(Discovery.SEED, HouseholdChoice.CHOSEN, List.of(chosen),
            chosen, 2, false, false);

        HomeState home = StateProjector.home(Catalogue.EMPTY, household, anyOnline, anyRefuses);

        assertThat(home.online()).isEqualTo(expected);
        assertThat(home.apiDisabled()).isEqualTo(anyRefuses);
    }

    @Test
    void theStatusResourceIsTheOnlyOneKeyedHome() {
        sonos.publish(Topologies.of(1, 1, 2));

        assertThat(sink.registered()).filteredOn(resource -> "home".equals(resource.key().value()))
            .containsExactly(SonosKinds.HOME);
        assertThat(SonosKinds.HOME.kind()).isEqualTo(SonosKinds.HOUSEHOLD);
    }
}
