package org.gregochr.home.sonos.command;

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

/** A speaker lost to us and found again, as the tests of it set it up. */
final class RelayOutOfReachRig {

    /** A load of a station's own address, to be played. */
    static final String BACK = "load(1,own,play)";

    private RelayOutOfReachRig() {
    }

    static RelayRoom room(RelayRig relay) {
        return relay.plays.rooms().of(RelayScript.player(1));
    }

    /** A room that has played the station through the relay for an hour: nothing is owed it. */
    static RelayRig anHourOn() throws Exception {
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

    static InetAddress speaker(RelayRig relay) {
        return relay.rig.sonos.topology().orElseThrow().player(RelayScript.player(1)).orElseThrow().address()
            .getAddress();
    }

    /** The room's listener ends so, and nothing is served any more. */
    static void ends(RelayRig relay, EndReason reason) {
        relay.stations.get(0).connected = false;
        relay.stations.get(0).endings =
            List.of(new Ending(speaker(relay), reason, relay.rig.time.ticker().getAsLong()));
    }

    static void offline(RelayRig relay) throws Exception {
        relay.rig.sonos.failAlways(Step.TRANSPORT_INFO, 1,
            new CallResult.Unreachable<Void>(Reason.CONNECT_REFUSED, Step.TRANSPORT_INFO));
        relay.rig.sonos.statusOf(1, false, false);
        relay.rig.sonos.statusChanged(1);
        now(relay);
    }

    static void online(RelayRig relay) {
        relay.rig.sonos.healAll();
        relay.rig.sonos.statusOf(1, true, false);
        relay.rig.sonos.statusChanged(1);
    }

    /** One tick; a room offline takes no command, so nothing of its queue is waited for. */
    static void now(RelayRig relay) throws Exception {
        if (relay.rig.sonos.status(RelayScript.player(1)).online()) {
            relay.tick();
        } else {
            relay.supervisor.tick();
        }
    }

    static void later(RelayRig relay, int seconds) throws Exception {
        for (int passed = 0; passed < seconds; passed += 2) {
            relay.advance(Duration.ofSeconds(2));
            now(relay);
        }
    }

    /** The speaker is found again, and its first report says so of the relay's address. */
    static void back(RelayRig relay, TransportState state) throws Exception {
        online(relay);
        relay.shows(1, state, relay.relayUri());
        relay.tick();
    }

    /** The loads of a station's own address, which give a room its music back; a later move is not one. */
    static List<String> givenBack(RelayRig relay) {
        return relay.loads().stream().filter(load -> load.startsWith("load(1,own")).toList();
    }
}
