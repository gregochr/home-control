package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A room a failed reload left stopped is owed its music until someone says what it is to play: a ramp or a grouping
 * command does not cost it that (docs/STEP-11.md 3.5).
 */
class ReloadDebtTest {

    private static final CallResult.TimedOut<Void> LOST = new CallResult.TimedOut<>(Step.PLAY);

    /** Room 1, grouped with room 2 or not, about to be moved to the relay, where both Plays fail. */
    private static RelayRig failing(boolean grouped) throws Exception {
        RelayRig relay = new RelayRig(SonosRig.ramping(1, 2));
        relay.rig.sonos.publish(grouped ? Topologies.grouped(2, 1, 2)
            : Topologies.groups(2, new int[] {1}, new int[] {2}));
        relay.playsDirectly(1);
        relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
        relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** As {@link #failing}, and the station's own address will not play either, so that the room is left owed. */
    private static RelayRig owedAfterIt(boolean grouped) throws Exception {
        RelayRig relay = failing(grouped);
        relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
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

    private static String key(RelayRig relay, int player) {
        return relay.rig.room(player).path().substring("rooms/".length());
    }

    private static void press(RelayRig relay, int player, String what) {
        String room = key(relay, player);
        switch (what) {
            case "pause" -> relay.commands.transport(room, TransportSpec.Action.PAUSE, "test");
            case "play" -> relay.commands.transport(room, TransportSpec.Action.PLAY, "test");
            case "next" -> relay.commands.transport(room, TransportSpec.Action.NEXT, "test");
            case "previous" -> relay.commands.transport(room, TransportSpec.Action.PREVIOUS, "test");
            case "favourite" -> relay.commands.favourite(room, RelayRig.ALIAS, null, "test");
            default -> ramp(relay, room);
        }
    }

    private static void ramp(RelayRig relay, String room) {
        try {
            relay.commands.ramp(room, Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":20,"to":10,"durationMs":1000}"""), "test");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void payments(RelayRig relay) throws Exception {
        for (int tick = 0; tick < 3; tick++) {
            relay.advance(Duration.ofSeconds(60));
            relay.tick();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void aRampDuringTheRecoverySendsNothingMoreThenAndTheRoomIsPaidAfterIt(int read) throws Exception {
        try (RelayRig relay = failing(false)) {
            during(relay, read, () -> ramp(relay, key(relay, 1)));

            relay.tick();
            // As its events would say, so that no new move is taken for the payment.
            relay.reportsBack(1);
            assertThat(relay.loads()).containsExactly("load(1,relay,play)");

            // The ordinary back-off, not the 10 s that follow a press.
            relay.advance(Duration.ofSeconds(5));
            relay.tick();

            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
            assertThat(relay.loads()).endsWith("load(1,own,play)");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void aRoomJoiningDuringTheRecoveryLeavesTheDebt(int read) throws Exception {
        try (RelayRig relay = failing(false)) {
            during(relay, read, () -> relay.rig.sonos.publish(Topologies.grouped(50, 1, 2)));

            relay.tick();
            relay.reportsBack(1);
            relay.advance(Duration.ofSeconds(5));
            relay.tick();

            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @ParameterizedTest
    @CsvSource({"ramp, true", "pause, false", "play, false", "next, false", "previous, false", "favourite, false"})
    void onlyACommandThatSaysWhatToPlayEndsADebtAlreadyOwed(String what, boolean paid) throws Exception {
        try (RelayRig relay = owedAfterIt(false)) {
            relay.tick();
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).owed).isNotNull();
            press(relay, 1, what);
            relay.settle();
            if ("favourite".equals(what)) {
                // Its own connection check ends once the room has been heard playing what was asked for.
                relay.reportsBack(1);
                relay.tick();
            }
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);

            payments(relay);

            assertThat(relay.loads().contains("load(1,own,play)")).isEqualTo(paid);
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).owed).isNull();
        }
    }

    @Test
    void whenTheRoomLeavesItsGroupTheNewCoordinatorInheritsWhatItHolds() throws Exception {
        try (RelayRig relay = owedAfterIt(true)) {
            relay.tick();
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).owed).isNotNull();
            String held = relay.rig.sonos.mediaNow(1);
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {1}, new int[] {2}));
            relay.shows(2, TransportState.STOPPED, held);
            relay.shows(1, TransportState.STOPPED, "x-rincon-queue:1");
            relay.rig.sonos.clearCalls();

            payments(relay);

            assertThat(relay.rig.sonos.transportNow(2)).isEqualTo(TransportState.PLAYING);
            assertThat(relay.loads()).containsExactly("load(2,own,play)");
        }
    }

    @Test
    void aMemberThatLeftLeavesTheDebtWithTheCoordinator() throws Exception {
        try (RelayRig relay = owedAfterIt(true)) {
            relay.tick();
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).owed).isNotNull();
            relay.reportsBack(1);
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {1}, new int[] {2}));
            relay.shows(2, TransportState.STOPPED, "x-rincon-queue:1");
            relay.rig.sonos.clearCalls();

            payments(relay);

            assertThat(relay.loads()).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void aRoomThatJoinedAnotherGroupIsOwedNothingEvenOnceItIsAloneAgain() throws Exception {
        try (RelayRig relay = owedAfterIt(false)) {
            relay.tick();
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).owed).isNotNull();
            relay.reportsBack(1);
            relay.rig.sonos.publish(Topologies.grouped(60, 2, 1));
            relay.tick();
            relay.rig.sonos.publish(Topologies.groups(70, new int[] {1}, new int[] {2}));
            relay.rig.sonos.clearCalls();

            payments(relay);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"was paused", "was told what to play"})
    void aNewCoordinatorThatDoesNotHoldItStoppedAndUntoldIsLeftAlone(String how) throws Exception {
        try (RelayRig relay = owedAfterIt(true)) {
            relay.tick();
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).owed).isNotNull();
            String held = relay.rig.sonos.mediaNow(1);
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {1}, new int[] {2}));
            relay.shows(1, TransportState.STOPPED, "x-rincon-queue:1");
            if ("was paused".equals(how)) {
                relay.shows(2, TransportState.PAUSED, held);
            } else {
                relay.shows(2, TransportState.STOPPED, held);
                press(relay, 2, "pause");
                relay.settle();
            }
            relay.rig.sonos.clearCalls();

            payments(relay);

            assertThat(relay.loads()).isEmpty();
        }
    }
}
