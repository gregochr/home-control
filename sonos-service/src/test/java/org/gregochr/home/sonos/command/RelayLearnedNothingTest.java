package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.testing.Current;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** A room with nothing to learn from. */
class RelayLearnedNothingTest {

    @Test
    void aRoomThatHasReportedNoMediaTeachesNothingAndTheDirectoryKnowsWhatItCanServe() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));
            relay.tick();
            assertThat(relay.stations).isEmpty();

            Current.stale(relay.directory, "id");
            assertThat(relay.directory.servable(RelayKey.of("id", "uri"))).isFalse();
            relay.directory.learn("id", "uri", new StationAddress("https://stream.example.com/one"));
            assertThat(relay.directory.servable(RelayKey.of("id", "uri"))).isTrue();
            Current.unsuitable(relay.directory, "id");
            assertThat(relay.directory.servable(RelayKey.of("id", "uri"))).isFalse();
        }
    }
}
