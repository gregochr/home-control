package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/**
 * A load of ours without a Play, into a room a person silenced, that never reaches the speaker: nothing there
 * changed, so
 * the person's next start in the app, on the address it holds, is still seen as one and ends the silence
 * (docs/STEP-11.md 3.5).
 */
class RelayStartAfterFailedLoadTest {

    @Test
    void aStartInTheAppAfterSuchALoadFailedStillEndsTheSilence() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.connected = false;
            relay.moved(1);
            String onRelay = relay.rig.sonos.mediaNow(1);
            relay.commands.transport(RelayDebtRulesTest.key(relay, 1), TransportSpec.Action.PAUSE, "test");
            relay.settle();
            relay.shows(1, TransportState.PAUSED, onRelay);
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.failNext(Step.SET_URI, 1, new CallResult.Unreachable<>(Reason.CONNECT_REFUSED,
                Step.SET_URI));
            relay.advance(Duration.ofSeconds(5));
            relay.tick();
            assertThat(relay.loads()).containsExactly("load(1,own,keep)");
            assertThat(relay.counts.silent(RelayScript.player(1))).isTrue();

            relay.shows(1, TransportState.PLAYING, onRelay);

            assertThat(relay.counts.silent(RelayScript.player(1))).isFalse();
        }
    }
}
