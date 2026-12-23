package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
        try {
            String room = relay.rig.room(1).path().substring("rooms/".length());
            relay.commands.transport(room, TransportSpec.Action.PAUSE, "test");
        } catch (RuntimeException e) {
            throw new IllegalStateException(e);
        }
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

    @Test
    void aPauseAcceptedBetweenTheLoadAndItsPlayRunsAfterBoth() throws Exception {
        try (RelayRig relay = failing(0)) {
            relay.rig.sonos.onCall(call -> {
                if ("load(1,relay,play)".equals(call)) {
                    act(relay, "command");
                }
            });

            relay.tick();

            assertThat(relay.rig.sonos.calls().stream()
                .filter(call -> call.startsWith("load(") || call.startsWith("play(") || call.startsWith("pause(")))
                .containsExactly("load(1,relay,play)", "play(1)", "pause(1)");
        }
    }
}
