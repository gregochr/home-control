package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** A speaker that connects to the relay just too late for the check, but before the load has read it. */
class RelayLateConnectionTest {

    @Test
    void oneThatConnectsBetweenTheDecisionAndTheReadIsNotLoadedOverItsSound() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.hungUp = true;
            relay.moved(1);
            relay.stations.get(0).connected = false;
            relay.rig.sonos.clearCalls();
            Gate read = relay.rig.sonos.hold(Step.TRANSPORT_INFO, 1);

            relay.advance(RelayPlays.CONNECT_WITHIN.plus(Duration.ofSeconds(1)));
            relay.supervisor.tick();
            read.awaitEntered();
            relay.stations.get(0).connected = true;
            relay.stations.get(0).hungUp = false;
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            read.release();
            relay.settle();

            assertThat(relay.loads()).isEmpty();
        }
    }
}
