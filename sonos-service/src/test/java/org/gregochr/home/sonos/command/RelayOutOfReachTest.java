package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A speaker out of reach comes back stopped: it gets its music back (docs/STEP-11.md 3.5, the owner's limits). */
class RelayOutOfReachTest {

    private static final CallResult.Unreachable<Void> GONE =
        new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.TRANSPORT_INFO);

    /** A room that has played the station through the relay for an hour. */
    private static RelayRig anHourOn() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.moved(1);
        relay.tick();
        for (int minute = 0; minute < 60; minute++) {
            relay.advance(Duration.ofMinutes(1));
            relay.tick();
        }
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static void stuck(RelayRig relay) {
        InetAddress speaker = relay.rig.sonos.topology().orElseThrow().player(RelayScript.player(1)).orElseThrow()
            .address().getAddress();
        relay.stations.get(0).connected = false;
        relay.stations.get(0).endings =
            List.of(new Ending(speaker, EndReason.WRITE_STUCK, relay.rig.time.ticker().getAsLong()));
    }

    private static void offline(RelayRig relay) {
        relay.rig.sonos.failAlways(Step.TRANSPORT_INFO, 1, GONE);
        relay.rig.sonos.statusOf(1, false, false);
        relay.rig.sonos.statusChanged(1);
    }

    /** Time passing; a room offline takes no command, so nothing of its queue is waited for. */
    private static void later(RelayRig relay, int minutes) throws Exception {
        for (int step = 0; step < minutes * 6; step++) {
            relay.advance(Duration.ofSeconds(10));
            now(relay);
        }
    }

    private static void now(RelayRig relay) throws Exception {
        if (relay.rig.sonos.status(RelayScript.player(1)).online()) {
            relay.tick();
        } else {
            relay.supervisor.tick();
        }
    }

    private static void back(RelayRig relay, TransportState state) throws Exception {
        relay.rig.sonos.healAll();
        relay.rig.sonos.statusOf(1, true, false);
        relay.rig.sonos.statusChanged(1);
        relay.shows(1, state, relay.relayUri());
        relay.tick();
    }

    @ParameterizedTest
    @ValueSource(strings = {"offline first", "write stuck first"})
    void aSpeakerGoneThreeMinutesThatComesBackStoppedGetsItsMusicBackOnce(String order) throws Exception {
        try (RelayRig relay = anHourOn()) {
            if ("offline first".equals(order)) {
                offline(relay);
                now(relay);
                stuck(relay);
            } else {
                stuck(relay);
                now(relay);
                offline(relay);
            }
            later(relay, 3);
            assertThat(relay.loads()).isEmpty();

            back(relay, TransportState.STOPPED);
            relay.stations.get(0).connected = true;
            later(relay, 1);
            if (!relay.loads().isEmpty()) {
                relay.reportsBack(1);
            }
            later(relay, 12);

            // Once: the usual move to the relay may follow it.
            assertThat(relay.loads()).filteredOn(load -> load.startsWith("load(1,own")).containsExactly("load(1,own,play)");
        }
    }
}
