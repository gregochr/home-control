package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What a group is shown doing is what its coordinator last reported. */
class ShowingTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);

    private static PlayerParts in(TransportState state) {
        return new PlayerParts(state, null, null, null, null, null, null, null, null, null);
    }

    @ParameterizedTest
    @CsvSource({"PLAYING, true", "TRANSITIONING, true", "PAUSED, false", "STOPPED, false"})
    void aMemberIsShownAsItsCoordinator(TransportState coordinator, boolean playing) {
        Map<PlayerId, PlayerParts> parts = Map.of(ONE, in(coordinator), TWO, in(TransportState.STOPPED));

        assertThat(Showing.playing(Topologies.grouped(1, 1, 2), parts, TWO)).isEqualTo(playing);
    }

    @ParameterizedTest
    @CsvSource({"PLAYING, true", "STOPPED, false"})
    void withoutATopologyAPlayerStandsForItself(TransportState state, boolean playing) {
        assertThat(Showing.playing(null, Map.of(TWO, in(state)), TWO)).isEqualTo(playing);
    }
}
