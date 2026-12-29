package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.device.TransportState;
import org.junit.jupiter.api.Test;

/**
 * A station that is slow to open is not restarted for ever: each try of a debt waits longer than the one before
 * (docs/STEP-11.md 3.5).
 */
class RelaySlowStationTest {

    private static final String BACK = "load(1,own,play)";

    private static RelayRoom room(RelayRig relay) {
        return relay.plays.rooms().of(RelayScript.player(1));
    }

    /** A room brought back to its station's own address, which has not opened yet. */
    private static RelayRig opening() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.moved(1);
        relay.tick();
        relay.rig.sonos.clearCalls();
        relay.stations.get(0).silence = Duration.ofSeconds(10);
        relay.tick();
        assertThat(relay.loads()).containsExactly(BACK);
        relay.rig.sonos.transportOf(1, TransportState.TRANSITIONING);
        return relay;
    }

    /** Every load restarts the opening; the station plays {@code needs} seconds after the last one, if left alone. */
    private static void run(RelayRig relay, int needs, int seconds) throws Exception {
        int loads = relay.loads().size();
        int since = 0;
        boolean playing = false;
        for (int second = 0; second < seconds; second++) {
            relay.advance(Duration.ofSeconds(1));
            since++;
            if (!playing && since == needs) {
                relay.rig.sonos.transportOf(1, TransportState.PLAYING);
                relay.reportsBack(1);
                playing = true;
            }
            relay.tick();
            if (relay.loads().size() > loads) {
                loads = relay.loads().size();
                since = 0;
                playing = false;
                relay.rig.sonos.transportOf(1, TransportState.TRANSITIONING);
            }
        }
    }

    @Test
    void aStationThatNeeds25SecondsFromALoadPlaysInTheEndAndIsThenLeftAlone() throws Exception {
        try (RelayRig relay = opening()) {
            run(relay, 25, 700);

            // Loaded again at 10 s, which restarts it, and at 30 s; the next wait, 40 s, is long enough.
            assertThat(relay.loads()).containsExactly(BACK, BACK, BACK);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
            assertThat(room(relay).owed).isNull();
        }
    }

    @Test
    void theWaitsBetweenTriesAre10Then20Then40Then80Then160Seconds() throws Exception {
        try (RelayRig relay = opening()) {
            int loads = 1;
            int since = 0;
            StringBuilder waits = new StringBuilder();
            for (int second = 0; second < 700; second++) {
                relay.advance(Duration.ofSeconds(1));
                since++;
                relay.tick();
                if (relay.loads().size() > loads) {
                    loads = relay.loads().size();
                    waits.append(since).append(' ');
                    since = 0;
                    relay.rig.sonos.transportOf(1, TransportState.TRANSITIONING);
                }
            }

            assertThat(waits.toString()).isEqualTo("10 20 40 80 160 ");
        }
    }

    @Test
    void aStationFoundPlayingJustBeforeTheDueTickIsNotLoadedAgainThoughNoReportSaidSo() throws Exception {
        try (RelayRig relay = opening()) {
            for (int second = 0; second < 9; second++) {
                relay.advance(Duration.ofSeconds(1));
                relay.tick();
            }
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);

            relay.advance(Duration.ofSeconds(1));
            relay.tick();
            relay.advance(Duration.ofMinutes(1));
            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }
}
