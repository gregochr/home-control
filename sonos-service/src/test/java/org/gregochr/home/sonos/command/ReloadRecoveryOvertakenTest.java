package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A move to the relay whose first Play fails is recovered from, but sends nothing more once the room has been commanded
 * or regrouped. The speaker is read after each failed Play, and each test acts during one of those reads.
 */
class ReloadRecoveryOvertakenTest {

    private static final CallResult.TimedOut<Void> LOST = new CallResult.TimedOut<>(Step.PLAY, false);

    /** A room playing its station directly, about to be moved to the relay, where Play will fail. */
    private static RelayRig failing(int failures) throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1, 2));
        relay.playsDirectly(1);
        relay.rig.sonos.clearCalls();
        for (int i = 0; i < failures; i++) {
            relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
        }
        return relay;
    }

    /** Acts once, at the read that follows the given number of Plays. */
    private static void during(RelayRig relay, int plays, Runnable action) {
        AtomicInteger sent = new AtomicInteger();
        AtomicBoolean done = new AtomicBoolean();
        relay.rig.sonos.onCall(call -> {
            if ("play(1)".equals(call)) {
                sent.incrementAndGet();
            } else if ("playing(1)".equals(call) && sent.get() == plays && done.compareAndSet(false, true)) {
                action.run();
            }
        });
    }

    private static void act(RelayRig relay, String what) {
        if ("regroup".equals(what)) {
            relay.rig.sonos.publish(Topologies.grouped(50, 2, 1));
            return;
        }
        pause(relay, 1);
    }

    private static CommandId pause(RelayRig relay, int player) {
        String room = relay.rig.room(player).path().substring("rooms/".length());
        return relay.commands.transport(room, TransportSpec.Action.PAUSE, "test");
    }

    private static void close(RelayRig relay) {
        try {
            relay.plays.close(Duration.ZERO);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> sends(RelayRig relay) {
        return relay.rig.sonos.calls().stream()
            .filter(call -> call.startsWith("load(") || call.startsWith("play(")).toList();
    }

    @ParameterizedTest
    @CsvSource({"command, 1", "command, 2", "regroup, 1", "regroup, 2"})
    void nothingMoreIsSentNorOwed(String what, int read) throws Exception {
        try (RelayRig relay = failing(2)) {
            during(relay, read, () -> act(relay, what));

            relay.tick();
            List<String> sent = sends(relay);
            Outcome outcome = relay.reloads().getFirst().outcome();
            relay.advance(Duration.ofMinutes(20));
            relay.tick();
            relay.tick();

            assertThat(sent).hasSize(read + 1).startsWith("load(1,relay,play)", "play(1)");
            assertThat(sends(relay)).isEqualTo(sent);
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).owed).isNull();
            assertThat(outcome).isInstanceOf(Outcome.Failed.class);
        }
    }

    @Test
    void aShutdownDuringRecoveryPlaysTheStationAndNotTheRelayAgain() throws Exception {
        try (RelayRig relay = failing(1)) {
            during(relay, 1, () -> close(relay));

            relay.tick();

            assertThat(sends(relay)).containsExactly("load(1,relay,play)", "play(1)", "load(1,own,play)", "play(1)");
        }
    }

    /**
     * The load is held until the pause can go no further: a pause of the coordinator's own room is queued behind the
     * reload, and one of a member's room, which has its own queue, waits for the coordinator's lock.
     */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void aPauseAcceptedBetweenTheLoadAndItsPlayRunsAfterBoth(int paused) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.grouped(1, 2))) {
            relay.playsDirectly(1);
            relay.rig.sonos.clearCalls();
            AtomicReference<CommandId> pause = new AtomicReference<>();
            relay.rig.sonos.onCall(call -> {
                if ("load(1,relay,play)".equals(call)) {
                    pause.set(pause(relay, paused));
                    if (paused != 1) {
                        // Sent, too, so that a pause that waits for nothing is seen between the load and its play.
                        Eventually.await("the pause to wait for the coordinator's lock, or to be sent",
                            () -> relay.rig.locks.probe().coordinatorQueueLength(RelayScript.player(1)) == 1
                                || relay.rig.sonos.calls().contains("pause(1)"));
                    }
                }
            });

            relay.tick();

            assertThat(pause.get()).isNotNull();
            assertThat(relay.rig.await(pause.get()).outcome()).isInstanceOf(Outcome.Succeeded.class);
            assertThat(relay.rig.sonos.calls().stream()
                .filter(call -> call.startsWith("load(") || call.startsWith("play(") || call.startsWith("pause(")))
                .containsExactly("load(1,relay,play)", "play(1)", "pause(1)");
        }
    }
}
