package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;

import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

class RoomSpeakersTest {

    @Test
    void withNoHouseholdReadAnyListenerMayBeTheRoomsAndNoAddressIsShown() {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.setTopology(null);
            FakeStation station = new FakeStation(null);
            station.hungUp = true;
            RoomSpeakers speakers = RoomSpeakers.of(rig.sonos, RelayScript.player(1));
            assertThat(speakers.on(station)).isFalse();

            station.listensFrom(InetAddress.ofLiteral("192.0.2.7"));

            assertThat(speakers.on(station)).isTrue();
            assertThat(speakers).hasToString("RoomSpeakers[0]");
        }
    }
}
