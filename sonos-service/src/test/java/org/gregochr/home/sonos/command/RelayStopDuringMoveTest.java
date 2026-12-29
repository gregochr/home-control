package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/**
 * A stop made in the Sonos app while a move's load is under way, after the load was seen to start: the move sends no
 * second Play (docs/STEP-11.md 3.5). No command of ours is there to count, only what is written down of the room.
 */
class RelayStopDuringMoveTest {

    @Test
    void aStopInTheAppBeforeAMovesSecondPlayLeavesTheRoomSilent() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.failAlways(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            AtomicBoolean done = new AtomicBoolean();
            relay.rig.sonos.onCall(call -> {
                if (call.startsWith("play(1") && done.compareAndSet(false, true)) {
                    String loaded = relay.rig.sonos.mediaNow(1);
                    relay.shows(1, TransportState.TRANSITIONING, loaded);
                    relay.shows(1, TransportState.STOPPED, loaded);
                }
            });

            relay.tick();

            assertThat(done).isTrue();
            assertThat(relay.counts.silent(RelayScript.player(1))).isTrue();
            assertThat(relay.rig.sonos.calls()).filteredOn(call -> call.startsWith("play(1")).hasSize(1);
        }
    }
}
