package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.testing.Current;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Debts, hand-backs and moves that did not come off the first time (docs/STEP-11.md 3.2 and 3.5). */
class RelayReviewTest {

    private static final PlayerId ONE = FakeIds.player(1);

    private static CallResult.Failure<?> timedOut(Step step) {
        return new CallResult.TimedOut<>(step);
    }

    private static List<String> sends(RelayRig relay) {
        return relay.rig.sonos.calls().stream()
            .filter(call -> call.startsWith("load(") || call.startsWith("play(") || call.startsWith("clear("))
            .toList();
    }

    /** A room on the relay whose station has gone quiet. */
    private static RelayRig quiet() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.moved(1);
        relay.stations.get(0).silence = Duration.ofSeconds(10);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** A room the relay has left stopped on its own station's address. */
    private static RelayRig owed() throws Exception {
        RelayRig relay = quiet();
        relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));
        relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));
        relay.tick();
        relay.reportsBack(1);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static void reachable(RelayRig relay, boolean online) {
        relay.rig.sonos.statusOf(1, online, false);
        relay.rig.sonos.statusChanged(1);
    }

    @Test
    void aRoomOwedItsMusicIsStillStartedAfterItsSpeakerWasAwayForMinutes() throws Exception {
        try (RelayRig relay = owed()) {
            reachable(relay, false);
            for (int i = 0; i < 6; i++) {
                relay.advance(Duration.ofSeconds(61));
                // Nothing can be queued for a speaker that is away, so there is nothing to wait for.
                relay.supervisor.tick();
            }
            assertThat(sends(relay)).isEmpty();
            assertThat(relay.plays.rooms().of(ONE).owed.tries()).isZero();
            // Backing off all the same.
            assertThat(relay.plays.rooms().of(ONE).backingOff()).isTrue();

            reachable(relay, true);
            relay.advance(Duration.ofSeconds(61));
            relay.tick();

            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void aLeftOverRoomWhoseSpeakerIsAwayUsesNoTry() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            reachable(relay, false);
            RelayEdgeTest.leftOver(relay, RelayRig.id());
            for (int i = 0; i < 6; i++) {
                relay.supervisor.tick();
                relay.advance(Duration.ofSeconds(61));
            }
            assertThat(relay.plays.rooms().of(ONE).recoveries).isZero();

            reachable(relay, true);
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anAddressThatArrivesAfterTheReadStillLeavesTheRoomPlaying(boolean heardMeanwhile) throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.applyLater(Step.SET_URI, 1, timedOut(Step.SET_URI));
            relay.tick();
            assertThat(relay.plays.rooms().of(ONE).owed).isNotNull();
            if (heardMeanwhile) {
                // Tried while the address has still not arrived: the room is moved there and then.
                relay.advance(Duration.ofSeconds(5));
                relay.tick();
            } else {
                relay.rig.sonos.applyNow();
                relay.advance(Duration.ofSeconds(5));
                relay.tick();
            }

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void aWayBackThatTheSpeakerCertainlyRefusedIsStillOwed() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failNext(Step.SET_URI, 1,
                new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.SET_URI));

            relay.tick();

            assertThat(relay.plays.rooms().of(ONE).owed).isNotNull();
            assertThat(relay.plays.rooms().of(ONE).owed.tries()).isZero();
        }
    }

    @Test
    void aRoomHeardPlayingIsNeverStartedAgainAfterItIsThenStopped() throws Exception {
        try (RelayRig relay = owed()) {
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            relay.shows(1, TransportState.STOPPED, RelayRig.URI);
            relay.rig.sonos.clearCalls();
            relay.advance(Duration.ofSeconds(61));

            relay.tick();

            assertThat(sends(relay)).isEmpty();
        }
    }

    @Test
    void shutdownAlsoHandsBackAnOwedRoomWhosePlayHadInFactWorked() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.shows(1, TransportState.PLAYING, relay.relayUri());
            Debts.owe(relay, ONE, RelayKeys.listed());
            relay.rig.sonos.clearCalls();

            relay.supervisor.giveBack(Duration.ZERO);
            relay.settle();

            assertThat(sends(relay)).containsExactly("load(1,own,play)", "play(1)");
        }
    }

    @Test
    void aCommandQueuedAheadOfTheHandBackDoesNotStopIt() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            Gate volume = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
            relay.commands.setVolume("room_1", Bodies.json("""
                {"volume":30}"""), "test");
            volume.awaitEntered();
            relay.rig.sonos.clearCalls();

            relay.supervisor.giveBack(Duration.ZERO);
            // Accepted after the hand-back is queued, so it is in the counts by the time the hand-back runs.
            relay.commands.transport("room_1", TransportSpec.Action.PLAY, "test");
            volume.release();
            relay.settle();

            assertThat(relay.loads()).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void aMoveStillBeingSentAtShutdownIsHandedBackAfterIt() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            Gate set = relay.rig.sonos.hold(Step.SET_URI, 1);
            relay.supervisor.tick();
            set.awaitEntered();
            relay.rig.sonos.clearCalls();

            relay.supervisor.giveBack(Duration.ZERO);
            set.release();
            relay.settle();

            assertThat(relay.loads()).containsExactly("load(1,own,play)");
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @Test
    void aBrowseThatFailsDoesNotKeepARoomFromItsStation() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failNext(Step.BROWSE, 1, timedOut(Step.BROWSE));

            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @Test
    void theStationTheRoomWasGivenIsJudgedNotItsReplacement() throws Exception {
        try (RelayRig relay = quiet()) {
            // The room's speaker is still on the station it was given.
            relay.stations.get(0).listening(true);
            Current.stale(relay.directory, RelayRig.id());
            relay.directory.learn(RelayRig.id(), RelayRig.URI,
                new org.gregochr.home.sonos.relay.StationAddress("https://stream.example.com/moved"));

            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            // The new station is not blamed for the old one.
            assertThat(relay.directory.servable(RelayKeys.listed())).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"skipped", "failed", "refused"})
    void aMoveThatLoadedNothingIsMadeLater(String why) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            switch (why) {
                case "skipped" -> relay.rig.sonos.failNext(Step.BROWSE, 1, timedOut(Step.BROWSE));
                case "failed" -> relay.rig.sonos.failNext(Step.SET_URI, 1,
                    new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.SET_URI));
                default -> relay.duringVerdict(() -> reachable(relay, false));
            }
            if ("refused".equals(why)) {
                relay.supervisor.tick();
                relay.supervisor.tick();
            } else {
                relay.tick();
                relay.tick();
            }
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            if ("refused".equals(why)) {
                reachable(relay, true);
            }

            relay.advance(Duration.ofSeconds(5));
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(relay.relayUri());
        }
    }

    @Test
    void aMoveThatFellBackToTheStationIsNotTriedAgain() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));
            relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));
            relay.tick();
            relay.reportsBack(1);
            relay.rig.sonos.clearCalls();

            relay.advance(Duration.ofSeconds(61));
            relay.tick();

            assertThat(sends(relay)).isEmpty();
            assertThat(relay.plays.rooms().of(ONE).pending).isNull();
        }
    }

    @Test
    void aRoomSentBackToItsStationCanBeMovedAgainOnceItIsLearnedAgain() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.tick();
            relay.reportsBack(1);
            relay.stations.get(0).silence = Duration.ZERO;

            assertThat(relay.plays.rooms().of(ONE).intent.relayed()).isFalse();
            relay.advance(Duration.ofMinutes(16));
            relay.tick();
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(relay.relayUri());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"PLAYING", "STOPPED"})
    void aRoomTurnedAwayByItsStationIsGivenTheStationsAddress(TransportState state) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.advance(Duration.ofSeconds(6));
            relay.tick();
            relay.shows(1, state, relay.relayUri());
            relay.rig.sonos.clearCalls();
            relay.stations.get(0).refused = true;

            relay.tick();

            // A stopped room is left stopped.
            assertThat(relay.loads()).containsExactly(state == TransportState.PLAYING
                ? "load(1,own,play)" : "load(1,own,keep)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"observed", "moved"})
    void theNoteOfWhatWasPlayedIsChangedUnderTheRecordsLock(String which) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            RelayRoom room = relay.plays.rooms().of(ONE);
            Thread writer = new Thread(() -> {
                if ("observed".equals(which)) {
                    relay.plays.observed(ONE, RelayRig.URI);
                } else {
                    room.onRelay(true);
                }
            });

            synchronized (room) {
                writer.start();
                while (writer.getState() != Thread.State.BLOCKED && writer.getState() != Thread.State.TERMINATED) {
                    Thread.onSpinWait();
                }
                assertThat(writer.getState()).isEqualTo(Thread.State.BLOCKED);
            }
            writer.join();
        }
    }

    @Test
    void aRampStillWaitingItsTurnHoldsAMoveBack() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(2))) {
            relay.rig.sonos.publish(Topologies.grouped(1, 1, 2));
            relay.playsDirectly(1);
            Gate volume = relay.rig.sonos.hold(Step.SET_VOLUME, 2);
            relay.commands.setVolume("room_2", Bodies.json("""
                {"volume":30}"""), "test");
            volume.awaitEntered();
            relay.commands.ramp("room_2", Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":30,"to":10,"durationMs":60000}"""), "test");

            // Long after the commands were accepted: it is that they have not run that holds the move.
            relay.advance(Duration.ofSeconds(11));
            relay.supervisor.tick();

            assertThat(relay.rig.queues.ledger().ramp(relay.rig.room(2))).isEmpty();
            assertThat(relay.plays.rooms().of(ONE).pending).isNull();
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            volume.release();
            relay.settle();
        }
    }

    @Test
    void aSlowLoadDoesNotUseUpTheTimeTheStopIsExpectedIn() {
        ManualTicker ticker = new ManualTicker();
        ReloadWindows windows = new ReloadWindows(ticker);
        windows.begin(List.of("room"));
        ticker.advance(ReloadWindows.LONGEST.minusSeconds(1));
        windows.sent(List.of("room"));

        ticker.advance(ReloadWindows.LONGEST.minusNanos(1));

        assertThat(windows.stopping("room")).isTrue();
        ticker.advance(Duration.ofNanos(1));
        assertThat(windows.stopping("room")).isFalse();
    }

    @Test
    void anOwedRoomFoundPlayingItsStationIsNotLoadedAgain() throws Exception {
        try (RelayRig relay = owed()) {
            // Heard again, though no event has said so yet.
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            relay.advance(Duration.ofSeconds(61));

            relay.tick();

            assertThat(sends(relay)).isEmpty();
            // Found playing, it is paid.
            assertThat(relay.plays.rooms().of(ONE).owed).isNull();
        }
    }

    @Test
    void aRoomStillHeardOnAFailedStationAfterEveryTryIsLeftAloneFromThenOn() throws Exception {
        try (RelayRig relay = quiet(); LogCapture log = new LogCapture(RelayFallbacks.class)) {
            relay.rig.sonos.failAlways(Step.SET_URI, 1, timedOut(Step.SET_URI));
            for (int i = 0; i <= RelayFallbacks.OWED_TRIES + 1; i++) {
                relay.tick();
                relay.advance(Duration.ofSeconds(61));
            }
            assertThat(relay.plays.rooms().of(ONE).leftOver).isTrue();
            relay.rig.sonos.clearCalls();

            relay.tick();
            relay.advance(Duration.ofSeconds(61));
            relay.tick();

            assertThat(sends(relay)).isEmpty();
            assertThat(log.messages()).isEmpty();
        }
    }
}
