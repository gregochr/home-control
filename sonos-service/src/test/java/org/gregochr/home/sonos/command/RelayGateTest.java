package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.QUEUE;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.after;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.moved;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.owed;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.report;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reports;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.room;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.Marker;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Whether a recovery may load a room is decided once, when it runs (docs/STEP-11.md 3.5). */
class RelayGateTest {

    private static final CallResult.TimedOut<Void> LOST = new CallResult.TimedOut<>(Step.PLAY);

    /** The speaker opens the station and is then stopped by someone else. */
    private static void stoppedByAnother(RelayRig relay, RelayRoom room) {
        room.speaker.observed(TransportState.TRANSITIONING, relay.counts.mark(), null);
        room.speaker.observed(TransportState.STOPPED, relay.counts.mark(), null);
    }

    /** The loads that start the room. */
    private static List<String> started(RelayRig relay) {
        return relay.loads().stream().filter(load -> load.endsWith(",play)")).toList();
    }

    /** Holds the room's queue inside a volume write until the gate is released. */
    private static Gate busy(RelayRig relay, int player) throws Exception {
        Gate gate = relay.rig.sonos.hold(Step.SET_VOLUME, player);
        relay.commands.setVolume(key(relay, player), Bodies.json("{\"volume\":20}"), "test");
        gate.awaitEntered();
        return gate;
    }

    private static void press(RelayRig relay, int player, TransportSpec.Action action) {
        relay.commands.transport(key(relay, player), action, "test");
    }

    /** Waits for what is queued on one room, with another's queue held. */
    private static void drain(RelayRig relay, int player) throws Exception {
        relay.rig.await(relay.rig.queues.enqueue(relay.rig.room(player), new Marker(), "marker"));
    }

    private static void fade(RelayRig relay, String extra) {
        relay.commands.ramp(key(relay, 1), Bodies.json("{\"rampKey\":\"r1\",\"curve\":\"linear\",\"from\":20,"
            + "\"to\":10,\"durationMs\":600000,\"thenOff\":true" + extra + "}"), "test");
    }

    private static void minutes(RelayRig relay) throws Exception {
        for (int tick = 0; tick < 3; tick++) {
            after(relay, 60);
        }
        after(relay, 600);
    }

    @ParameterizedTest
    @ValueSource(strings = {"running", "waiting to start"})
    void aFadeThatHasNotEndedBlocksNothing(String fade) throws Exception {
        try (RelayRig relay = moved(true, false)) {
            reports(relay, TransportState.PLAYING);
            fade(relay, "running".equals(fade) ? ""
                : ",\"startAt\":\"" + relay.rig.clock.instant().plusSeconds(600) + "\"");
            relay.settle();
            relay.stations.getFirst().listening(true);
            relay.stations.getFirst().silence = Duration.ofSeconds(10);

            relay.tick();

            assertThat(started(relay)).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void aFadeThatHasNotEndedBlocksNothingForASpeakerThatNeverConnected() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            fade(relay, "");
            relay.settle();
            reports(relay, TransportState.STOPPED);

            after(relay, 5);

            assertThat(started(relay)).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void aPlayStillToRunMakesTheRecoveryWaitAndItIsThenRefused() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            reports(relay, TransportState.STOPPED);
            relay.advance(Duration.ofSeconds(5));
            Gate held = busy(relay, 1);
            relay.supervisor.tick();
            press(relay, 1, TransportSpec.Action.PAUSE);

            held.release();
            relay.settle();
            minutes(relay);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aPauseOnAnotherRoomOfTheGroupStillToRunAtTheGateEndsTheRecovery() throws Exception {
        try (RelayRig relay = moved(false, true)) {
            reports(relay, TransportState.STOPPED);
            relay.advance(Duration.ofSeconds(5));
            Gate first = busy(relay, 1);
            relay.supervisor.tick();
            // Waits behind the write for the group's lock, or takes it before the reload does: never run yet.
            press(relay, 2, TransportSpec.Action.PAUSE);

            first.release();
            relay.settle();
            minutes(relay);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aCommandThatExpiresUnrunLetsTheMusicComeBack() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            reports(relay, TransportState.STOPPED);
            relay.advance(Duration.ofSeconds(5));
            Gate held = busy(relay, 1);
            press(relay, 1, TransportSpec.Action.PLAYPAUSE);
            relay.supervisor.tick();
            relay.advance(Duration.ofSeconds(6));

            held.release();
            relay.settle();
            relay.tick();

            assertThat(started(relay)).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void commandsStillToRunForTenMinutesEndTheDebt() throws Exception {
        try (RelayRig relay = owed(true)) {
            Gate held = busy(relay, 2);
            press(relay, 2, TransportSpec.Action.PAUSE);
            for (int minute = 0; minute < 11; minute++) {
                relay.advance(Duration.ofSeconds(60));
                relay.supervisor.tick();
                drain(relay, 1);
            }
            assertThat(room(relay, 1).owed).isNull();

            held.release();
            relay.settle();
            minutes(relay);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aWaitQueuesNoReload() throws Exception {
        try (RelayRig relay = owed(true)) {
            relay.advance(Duration.ofSeconds(60));
            Gate held = busy(relay, 2);
            press(relay, 2, TransportSpec.Action.PAUSE);
            int before = relay.reloads().size();

            relay.supervisor.tick();
            drain(relay, 1);
            relay.supervisor.tick();
            drain(relay, 1);

            assertThat(relay.reloads()).hasSize(before);
            held.release();
        }
    }

    @Test
    void aPausePressedJustBeforeARoomJoinsReachesTheGroup() throws Exception {
        try (RelayRig relay = owed(false)) {
            Gate held = busy(relay, 2);
            relay.commands.group(key(relay, 2), Bodies.json("{\"to\":\"" + key(relay, 1) + "\"}"), "test");
            press(relay, 2, TransportSpec.Action.PAUSE);

            held.release();
            relay.settle();
            minutes(relay);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aRoomPausedAloneBeforeItJoinedDoesNotStopTheGroupsMusicComingBack() throws Exception {
        try (RelayRig relay = owed(false)) {
            press(relay, 2, TransportSpec.Action.PAUSE);
            relay.settle();
            relay.commands.group(key(relay, 2), Bodies.json("{\"to\":\"" + key(relay, 1) + "\"}"), "test");
            relay.settle();
            relay.rig.sonos.clearCalls();

            minutes(relay);

            assertThat(started(relay)).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void anOwedRoomSeenPlayingSomethingElseSinceIsNotStartedWhenItStops() throws Exception {
        try (RelayRig relay = owed(false)) {
            String held = relay.rig.sonos.mediaNow(1);
            report(relay, 1, TransportState.PLAYING, QUEUE);
            report(relay, 1, TransportState.STOPPED, held);
            relay.rig.sonos.clearCalls();

            minutes(relay);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aPlayingReportedWhileTheFailingPlayIsOutCounts() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
            relay.rig.sonos.onCall(call -> {
                if (call.startsWith("load(1,relay")) {
                    report(relay, 1, TransportState.PLAYING, relay.relayUri());
                    report(relay, 1, TransportState.STOPPED, relay.relayUri());
                }
            });
            relay.rig.sonos.clearCalls();

            relay.tick();
            minutes(relay);

            assertThat(started(relay)).containsExactly("load(1,relay,play)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"a check", "a debt", "a debt ten minutes on"})
    void aStartHeldInTheQueueAsksAgainWhenItRuns(String what) throws Exception {
        try (RelayRig relay = what.startsWith("a debt") ? owed(false) : moved(true, false)) {
            if (!what.startsWith("a debt")) {
                reports(relay, TransportState.STOPPED);
            }
            relay.advance(Duration.ofSeconds(5));
            Gate held = busy(relay, 1);
            relay.supervisor.tick();
            if (what.endsWith("on")) {
                relay.advance(Duration.ofMinutes(10));
            } else {
                reports(relay, TransportState.PLAYING);
                reports(relay, TransportState.STOPPED);
            }

            held.release();
            relay.settle();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aStopThatOurOwnLoadCausedIsNotTheFirstStopOnceTheRoomWasOpening() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            reports(relay, TransportState.STOPPED);
            reports(relay, TransportState.TRANSITIONING);
            relay.advance(Duration.ofSeconds(40));
            reports(relay, TransportState.STOPPED);

            relay.tick();
            minutes(relay);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aRoomThatNeverReportsAStopIsTriedPastHalfAMinute() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            reports(relay, TransportState.TRANSITIONING);
            relay.rig.sonos.failAlways(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI));
            for (int seconds : new int[] {10, 10, 20}) {
                after(relay, seconds);
            }
            relay.rig.sonos.healAll();
            relay.rig.sonos.clearCalls();

            after(relay, 60);

            assertThat(started(relay)).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void aTryHeldPastTenMinutesThatThenFailsMakesNoNewDebt() throws Exception {
        try (RelayRig relay = owed(false)) {
            relay.advance(Duration.ofSeconds(5));
            Gate load = relay.rig.sonos.hold(Step.SET_URI, 1);
            relay.supervisor.tick();
            load.awaitEntered();
            relay.advance(Duration.ofMinutes(11));
            relay.rig.sonos.failAlways(Step.PLAY, 1, LOST);

            load.release();
            relay.settle();
            relay.tick();

            assertThat(room(relay, 1).owed).isNull();
        }
    }

    @Test
    void aPausePressedWhileARecoverysLoadFailsStopsItsSecondPlay() throws Exception {
        try (RelayRig relay = owed(true)) {
            relay.advance(Duration.ofSeconds(60));
            relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
            Gate load = relay.rig.sonos.hold(Step.SET_URI, 1);
            relay.supervisor.tick();
            load.awaitEntered();
            press(relay, 2, TransportSpec.Action.PAUSE);

            load.release();
            relay.settle();
            minutes(relay);

            assertThat(relay.rig.sonos.calls()).filteredOn("play(1)"::equals).hasSize(1);
            assertThat(started(relay)).hasSize(1);
        }
    }

    @Test
    void anOlderCommandStillToRunCountsBehindANewerOneThatHasRun() throws Exception {
        try (RelayRig relay = owed(true)) {
            relay.advance(Duration.ofSeconds(60));
            Gate held = busy(relay, 1);
            press(relay, 1, TransportSpec.Action.PAUSE);
            press(relay, 2, TransportSpec.Action.NEXT);
            drain(relay, 2);
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {1}, new int[] {2}));

            assertThat(relay.counts.pending(RelayScript.player(1), command -> relay.rig.queues.status(command)
                .filter(status -> status.phase() != CommandStatus.Phase.FINAL).isPresent())).isTrue();

            held.release();
        }
    }

    @Test
    void theRoomThatTakesTheStationOverIsStartedThoughTheOldOneHasBeenPlayedSince() throws Exception {
        try (RelayRig relay = owed(true)) {
            String held = relay.rig.sonos.mediaNow(1);
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {1}, new int[] {2}));
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(
                FavouritePlay.played(QUEUE)));
            relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
            relay.settle();
            relay.shows(1, TransportState.PLAYING, QUEUE);
            relay.shows(2, TransportState.STOPPED, held);
            relay.rig.sonos.clearCalls();

            minutes(relay);

            assertThat(started(relay)).containsExactly("load(2,own,play)");
        }
    }

    @Test
    void aStopIsUndoneOnceForAPlayHoweverOftenTheRoomIsMoved() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            RelayRoom room = room(relay, 1);
            RecoveryGate gate = new RecoveryGate(relay.counts, relay.plays, command -> false,
                relay.rig.time.ticker());
            Mark first = relay.plays.loading(RelayScript.player(1), relay.relayUri());
            relay.plays.ended(RelayScript.player(1), true);
            stoppedByAnother(relay, room);
            Recovery one = gate.recovery(RelayScript.player(1), RecoveryGate.Cause.load(first));
            assertThat(one.ask()).isEqualTo(Recovery.Answer.START);
            one.starting();
            assertThat(one.ask()).as("the same undoing, tried again").isEqualTo(Recovery.Answer.START);

            stoppedByAnother(relay, room);

            assertThat(one.ask()).isEqualTo(Recovery.Answer.SILENCED);
        }
    }

    @Test
    void aStopIsJudgedByThePlayItFollowedOnWhicheverRoomHasItNow() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            RecoveryGate gate = new RecoveryGate(relay.counts, relay.plays, command -> false,
                relay.rig.time.ticker());
            Mark earlier = relay.counts.mark();
            stoppedByAnother(relay, room(relay, 2));
            gate.recovery(RelayScript.player(2), new RecoveryGate.Cause(earlier, true, earlier, earlier.at()))
                .starting();
            Mark play = relay.counts.mark();
            stoppedByAnother(relay, room(relay, 1));
            RecoveryGate.Cause cause = new RecoveryGate.Cause(play, true, play, play.at());
            gate.recovery(RelayScript.player(1), cause).starting();

            assertThat(gate.recovery(RelayScript.player(2), cause).ask())
                .as("its own stop of an earlier play says nothing, nor the first room's undone one")
                .isEqualTo(Recovery.Answer.START);
            stoppedByAnother(relay, room(relay, 2));
            assertThat(gate.recovery(RelayScript.player(2), cause).ask())
                .as("a second stop of the play that had one undone").isEqualTo(Recovery.Answer.SILENCED);
        }
    }

    @Test
    void aDebtIsOfTheMusicLastAskedBeforeItAndElseOfItsLoad() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.counts.sounding(RelayScript.player(1));
            Mark asked = relay.counts.sounded(RelayScript.player(1), 0).orElseThrow();
            Mark load = relay.counts.mark();
            relay.plays.debts().owe(RelayScript.player(1), RelayKeys.listed(), load, Set.of());
            assertThat(room(relay, 1).owed.cause().play()).isEqualTo(asked);

            relay.counts.sounding(RelayScript.player(2));
            relay.plays.debts().owe(RelayScript.player(2), RelayKeys.listed(), load, Set.of());
            assertThat(room(relay, 2).owed.cause().play()).as("asked for since the load").isEqualTo(load);
        }
    }

    @Test
    void onlyTheNewestPlaysThatHadAStopUndoneAreRemembered() {
        RelayRooms rooms = new RelayRooms(() -> 0L);
        for (long play = 1; play <= 65; play++) {
            rooms.undone(play, 100 + play);
        }

        assertThat(rooms.mayUndo(1, 999)).as("forgotten").isTrue();
        assertThat(rooms.mayUndo(2, 999)).isFalse();
        assertThat(rooms.mayUndo(65, 165)).as("the same stop").isTrue();
    }

    @Test
    void theFinalPauseOfAFadeThatLandsDuringAReloadIsNotUndone() throws Exception {
        try (RelayRig relay = owed(true)) {
            relay.advance(Duration.ofSeconds(60));
            relay.rig.sonos.failAlways(Step.PLAY, 1, LOST);
            Gate load = relay.rig.sonos.hold(Step.SET_URI, 1);
            relay.supervisor.tick();
            load.awaitEntered();
            relay.commands.ramp(key(relay, 2), Bodies.json("{\"rampKey\":\"r1\",\"curve\":\"linear\",\"from\":20,"
                + "\"to\":10,\"durationMs\":1000,\"thenOff\":true}"), "test");
            relay.advance(Duration.ofSeconds(2));

            load.release();
            relay.settle();
            relay.advance(Duration.ofSeconds(2));
            relay.settle();
            assertThat(relay.rig.sonos.calls()).contains("pause(1)");
            relay.rig.sonos.healAll();
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            relay.rig.sonos.clearCalls();
            minutes(relay);

            assertThat(started(relay)).isEmpty();
        }
    }
}
