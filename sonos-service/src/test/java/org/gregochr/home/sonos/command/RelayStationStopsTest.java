package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.after;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reports;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A station played by its number is a person's play, as a favourite's is, in what a stop means (STEP-11 3.5). */
class RelayStationStopsTest {

    private static final String STATION = "{\"item\":{\"provider\":\"global-player\",\"type\":\"station\","
        + "\"id\":\"global_svc_901\"}}";
    private static final String REPORTED = "x-sonosapi-stream:global_svc_901?sid=279&flags=40&sn=1";

    private static RelayRig rig(boolean connected) {
        RelayRig relay = new RelayRig(SonosRig.ramping(1, 2));
        relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
        relay.rig.sonos.favouritesAre(new CallResult.Ok<>(List.of()));
        relay.onNewStation = station -> station.connected = connected;
        return relay;
    }

    private static void playsByNumber(RelayRig relay) throws Exception {
        relay.commands.item(key(relay, 1), Bodies.json(STATION), SonosRig.CLIENT);
        relay.settle();
    }

    /** Played by number, learned from the speaker and moved to the relay. */
    private static RelayRig moved(boolean connected) throws Exception {
        RelayRig relay = rig(connected);
        playsByNumber(relay);
        relay.rig.sonos.loadedOf(1, REPORTED, RelayRig.TRACK);
        relay.shows(1, TransportState.PLAYING, REPORTED);
        relay.advance(Duration.ofSeconds(10));
        relay.tick();
        assertThat(relay.loads()).containsExactly("load(1,relay,play)");
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static List<String> started(RelayRig relay) {
        return relay.loads().stream().filter(load -> load.endsWith(",play)")).toList();
    }

    private static void press(RelayRig relay, TransportSpec.Action action) throws Exception {
        relay.commands.transport(key(relay, 1), action, SonosRig.CLIENT);
        relay.settle();
    }

    private static boolean silent(RelayRig relay) {
        return relay.counts.silent(RelayScript.player(1));
    }

    @Test
    void aStationPlayedAfterAPauseIsMusicAgain() throws Exception {
        try (RelayRig relay = rig(true)) {
            press(relay, TransportSpec.Action.PAUSE);
            assertThat(silent(relay)).isTrue();

            playsByNumber(relay);

            assertThat(silent(relay)).isFalse();
        }
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    void aStopTwoSecondsAfterAStationWasMovedIsOursOnlyIfTheSpeakerNeverConnected(boolean connected, boolean back)
        throws Exception {
        try (RelayRig relay = moved(connected)) {
            relay.advance(Duration.ofSeconds(2));
            reports(relay, TransportState.STOPPED);

            after(relay, 9);

            assertThat(started(relay)).hasSize(back ? 1 : 0);
            assertThat(silent(relay)).isEqualTo(!back);
        }
    }

    @Test
    void shutdownHandsAPlayingStationBackByItsNumber() throws Exception {
        try (RelayRig relay = moved(true)) {
            reports(relay, TransportState.PLAYING);

            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();

            assertThat(relay.loads()).containsExactly("load(1,own,play)");
            assertThat(relay.rig.sonos.mediaNow(1)).startsWith("x-sonosapi-stream:global_svc_901?sid=279");
        }
    }

    @Test
    void shutdownDoesNotStartAStationRoomToldToBeSilent() throws Exception {
        try (RelayRig relay = moved(true)) {
            press(relay, TransportSpec.Action.PAUSE);
            relay.rig.sonos.clearCalls();

            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();

            assertThat(relay.loads()).isNotEmpty();
            assertThat(started(relay)).isEmpty();
        }
    }
}
