package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/**
 * A speaker that connects to the relay, says it plays and never reads looks fine until the relay's write blocks and that
 * listener is dropped; from then on it is a room with nobody connected (docs/STEP-11.md 3.5).
 */
class RelayDroppedListenerTest {

    private static final String BACK = "load(1,own,play)";

    private static RelayRoom room(RelayRig relay) {
        return relay.plays.rooms().of(RelayScript.player(1));
    }

    private static void later(RelayRig relay) throws Exception {
        relay.advance(Duration.ofSeconds(11));
        relay.tick();
    }

    @Test
    void aListenerDroppedWhileTheDebtIsOpenHasTheRoomThatStillSaysItPlaysGivenItsStation() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.rig.sonos.clearCalls();
            assertThat(room(relay).owed).isNotNull();

            relay.stations.get(0).connected = false;
            later(relay);

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void aListenerDroppedAfterTheDebtWasPaidAndTheCheckWasOverOpensNoneAgainAndTheStopThatFollowsIsAPersons() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.tick();
            // The connection check has had its look too: nothing is left open.
            later(relay);
            relay.rig.sonos.clearCalls();
            assertThat(room(relay).owed).isNull();

            relay.stations.get(0).connected = false;
            later(relay);
            assertThat(relay.loads()).isEmpty();
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            relay.reportsBack(1);
            later(relay);
            later(relay);

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.counts.silent(RelayScript.player(1))).isTrue();
        }
    }
}
