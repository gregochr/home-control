package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.after;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.moved;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reports;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** When a silent, vanished or stopped room is started, and when it is left alone (docs/STEP-11.md 3.5). */
class RelayStartingTest {

    private static final String BACK = "load(1,own,play)";

    private static List<String> started(RelayRig relay) {
        return relay.loads().stream().filter(load -> load.endsWith(",play)")).toList();
    }

    private static boolean silent(RelayRig relay, int player) {
        return relay.counts.silent(RelayScript.player(player));
    }

    private static void press(RelayRig relay, TransportSpec.Action action) throws Exception {
        relay.commands.transport(key(relay, 1), action, "test");
        relay.settle();
    }

    /** A room on the relay, seen playing. */
    private static RelayRig playing() throws Exception {
        RelayRig relay = moved(true, false);
        reports(relay, TransportState.PLAYING);
        after(relay, 6);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static void reachable(RelayRig relay, boolean online) {
        relay.rig.sonos.statusOf(1, online, false);
        relay.rig.sonos.statusChanged(1);
    }

    /** A press the service refuses, the speaker being out of reach for a moment. */
    private static void refused(RelayRig relay, TransportSpec.Action action) {
        reachable(relay, false);
        assertThatThrownBy(() -> relay.commands.transport(key(relay, 1), action, "test"))
            .isInstanceOf(CommandRejectedException.class);
        reachable(relay, true);
    }

    private static Gate hold(RelayRig relay) throws Exception {
        Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
        relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
        held.awaitEntered();
        return held;
    }

    @ParameterizedTest
    @ValueSource(strings = {"refused", "expired", "toggle refused"})
    void aRoomThatPlaysOnThroughAPauseNotCarriedOutIsNotMovedUntilMusicIsWanted(String how) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            relay.playsDirectly(1);
            if ("expired".equals(how)) {
                Gate held = hold(relay);
                relay.commands.transport(key(relay, 1), TransportSpec.Action.PAUSE, "test");
                relay.advance(Duration.ofMinutes(2));
                held.release();
                relay.settle();
            } else {
                refused(relay, "refused".equals(how)
                    ? TransportSpec.Action.PAUSE : TransportSpec.Action.PLAYPAUSE);
            }
            relay.rig.sonos.clearCalls();

            relay.advance(Duration.ofMinutes(11));
            relay.tick();
            relay.tick();
            assertThat(relay.loads()).isEmpty();

            press(relay, TransportSpec.Action.PLAY);
            relay.advance(Duration.ofMinutes(11));
            relay.tick();
            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
        }
    }

    @Test
    void aStopInTheAppIsHeardAfterAPlayThatFellBackFromTheRelay() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            relay.rig.sonos.failNext(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI));
            relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
            relay.settle();
            reports(relay, TransportState.PLAYING);
            relay.advance(Duration.ofSeconds(31));

            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            reports(relay, TransportState.STOPPED);
            relay.tick();

            assertThat(silent(relay, 1)).isTrue();
        }
    }

    @Test
    void theReportsOfOurOwnMoveDoNotEndASilencePressedBeforeThem() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            refused(relay, TransportSpec.Action.PAUSE);

            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            relay.shows(1, TransportState.PLAYING, relay.relayUri());

            assertThat(silent(relay, 1)).isTrue();
        }
    }

    @Test
    void aMovedRoomFoundPlayingAtItsCheckIsStillLeftAtOnceWhenItsStationFails() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            after(relay, 11);
            relay.rig.sonos.clearCalls();
            relay.stations.get(0).failedJoins = 3;

            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,own,play)");
        }
    }

    @Test
    void aPausePressedBetweenTheDecisionToMoveAndTheSendStopsTheMove() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            relay.playsDirectly(1);
            relay.onNewStation = station -> station.onAwaitAudio(
                () -> refused(relay, TransportSpec.Action.PAUSE));
            relay.rig.sonos.clearCalls();

            relay.tick();
            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aStopReportedInsideTheLoadsOwnCallIsOursUnlessASpeakerConnected(boolean connected) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            relay.onNewStation = station -> station.connected = connected;
            relay.playsDirectly(1);
            relay.rig.sonos.onCall(call -> {
                if (call.startsWith("load(1,")) {
                    relay.rig.sonos.onCall(next -> { });
                    relay.shows(1, TransportState.TRANSITIONING, relay.relayUri());
                    relay.shows(1, TransportState.STOPPED, relay.relayUri());
                }
            });

            relay.tick();
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            after(relay, 6);
            after(relay, 11);

            assertThat(silent(relay, 1)).isEqualTo(connected);
            assertThat(started(relay)).hasSize(connected ? 1 : 2);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aStopReportedAfterTheTimeToConnectButBeforeTheTickIsStillOurs(boolean connected) throws Exception {
        try (RelayRig relay = moved(connected, false)) {
            relay.advance(RelayPlays.CONNECT_WITHIN.plusMillis(300));
            reports(relay, TransportState.TRANSITIONING);
            reports(relay, TransportState.STOPPED);

            relay.tick();
            after(relay, 1);
            after(relay, 11);

            assertThat(silent(relay, 1)).isEqualTo(connected);
            assertThat(started(relay)).hasSize(connected ? 0 : 1);
        }
    }

    @Test
    void theSilenceOfADoubtedStopIsWrittenBeforeTheDoubtIsCleared() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            relay.advance(Duration.ofSeconds(31));
            RelayRoom room = relay.plays.rooms().of(RelayScript.player(1));
            reports(relay, TransportState.STOPPED);
            assertThat(room.speaker.doubt()).isPresent();
            Thread judging;
            synchronized (relay.counts.intents) {
                judging = new Thread(relay.supervisor::tick);
                judging.start();
                while (judging.getState() != Thread.State.BLOCKED) {
                    Thread.onSpinWait();
                }
                assertThat(room.speaker.doubt()).isPresent();
            }
            judging.join();
        }
    }

    @Test
    void aReadThatThrowsLeavesTheDoubtedStopSomeones() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            relay.advance(Duration.ofSeconds(31));
            reports(relay, TransportState.STOPPED);
            relay.rig.sonos.onCall(call -> {
                if (call.startsWith("playing(1")) {
                    throw new IllegalStateException("the read broke");
                }
            });

            assertThatThrownBy(relay.supervisor::tick).isInstanceOf(IllegalStateException.class);

            assertThat(silent(relay, 1)).isTrue();
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).speaker.doubt()).isEmpty();
        }
    }

    @Test
    void aStopReportedAfterAWayBackThatFailedIsStillOurFailedMove() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            for (int play = 0; play < 3; play++) {
                relay.rig.sonos.failNext(Step.PLAY, 1, RelayDebtRulesTest.LOST);
            }
            after(relay, 6);
            relay.rig.sonos.clearCalls();
            relay.advance(Duration.ofSeconds(1));
            reports(relay, TransportState.TRANSITIONING);
            reports(relay, TransportState.STOPPED);

            after(relay, 11);
            after(relay, 60);

            assertThat(silent(relay, 1)).isFalse();
            assertThat(started(relay)).containsExactly(BACK);
        }
    }

    /** Room 1 drops out of the groups for so long, and is found again, stopped. */
    private static void vanishes(RelayRig relay, int minutes, Runnable meanwhile) throws Exception {
        reachable(relay, false);
        relay.rig.sonos.publish(Topologies.groups(80, new int[] {2}));
        meanwhile.run();
        for (int minute = 0; minute < minutes; minute++) {
            relay.advance(Duration.ofSeconds(60));
            relay.supervisor.tick();
        }
        relay.rig.sonos.statusOf(1, true, false);
        relay.rig.sonos.publish(Topologies.groups(90, new int[] {1}, new int[] {2}));
        relay.rig.sonos.statusChanged(1);
        reports(relay, TransportState.STOPPED);
        after(relay, 11);
        after(relay, 60);
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 12})
    void aRoomThatVanishesKeepsItsDebtForTheTenMinutes(int minutes) throws Exception {
        try (RelayRig relay = RelayDebtRulesTest.owed(false)) {
            vanishes(relay, minutes, () -> { });

            assertThat(started(relay)).hasSize(minutes < 10 ? 1 : 0);
        }
    }

    @Test
    void aRoomThatVanishesAfterItsGroupWasTakenOverIsOwedNothing() throws Exception {
        try (RelayRig relay = RelayDebtRulesTest.owed(true)) {
            String held = relay.rig.sonos.mediaNow(1);
            relay.rig.sonos.loadedOf(2, held, null);
            relay.rig.sonos.transportOf(2, TransportState.STOPPED);
            vanishes(relay, 3, () -> relay.shows(2, TransportState.STOPPED, held));

            assertThat(started(relay)).containsExactly("load(2,own,play)");
        }
    }

    @Test
    void whatIsAskedOfAVanishedRoomIsWrittenDownThoughItIsAnswered404() throws Exception {
        try (RelayRig relay = playing()) {
            String key = key(relay, 1);
            relay.rig.sonos.publish(Topologies.groups(80, new int[] {2}));

            assertThatThrownBy(() -> relay.commands.transport(key, TransportSpec.Action.PAUSE, "test"))
                .isInstanceOf(CommandRejectedException.class);
            assertThat(silent(relay, 1)).isTrue();
            assertThatThrownBy(() -> relay.commands.favourite(key, RelayRig.ALIAS, null, "test"))
                .isInstanceOf(CommandRejectedException.class);
            assertThat(silent(relay, 1)).isFalse();
        }
    }

    @Test
    void aLateStopWhoseReadFindsTheRoomPlayingCountsAsHeardSoALaterStopIsSomeones() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            reports(relay, TransportState.STOPPED);
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            relay.tick();
            relay.rig.sonos.clearCalls();

            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            after(relay, 6);
            after(relay, 11);

            assertThat(started(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"reported", "read"})
    void aRoomWeMovedThatConnectedAndIsFoundStoppedIsGivenItsStationWithoutPlaying(String how) throws Exception {
        try (RelayRig relay = moved(true, false)) {
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            if ("reported".equals(how)) {
                reports(relay, TransportState.TRANSITIONING);
                reports(relay, TransportState.STOPPED);
            }

            after(relay, 11);
            after(relay, 60);

            assertThat(silent(relay, 1)).isTrue();
            assertThat(relay.loads()).containsExactly("load(1,own,keep)");
        }
    }

    @Test
    void aRoomWeMovedThatConnectedAndIsStillOpeningIsGivenItsStationAndPlayed() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            reports(relay, TransportState.TRANSITIONING);
            relay.rig.sonos.transportOf(1, TransportState.TRANSITIONING);

            after(relay, 11);

            assertThat(started(relay)).containsExactly(BACK);
        }
    }

    @Test
    void aPlayWhosePauseIsReportedLateAndWhoseSpeakerNeverComesBackIsGivenItsStation() throws Exception {
        try (RelayRig relay = playing()) {
            relay.advance(Duration.ofSeconds(31));
            press(relay, TransportSpec.Action.PAUSE);
            press(relay, TransportSpec.Action.PLAY);
            relay.tick();
            reports(relay, TransportState.PAUSED);
            reports(relay, TransportState.TRANSITIONING);
            relay.rig.sonos.transportOf(1, TransportState.TRANSITIONING);
            relay.rig.sonos.clearCalls();

            after(relay, 11);

            assertThat(started(relay)).containsExactly(BACK);
        }
    }

    @Test
    void aRoomThatVanishesRightAfterAMoveAndComesBackStoppedIsGivenItsMusic() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            relay.advance(Duration.ofSeconds(2));
            reachable(relay, false);
            relay.rig.sonos.publish(Topologies.groups(80, new int[] {2}));
            relay.supervisor.tick();
            relay.advance(Duration.ofSeconds(16));
            relay.supervisor.tick();
            relay.rig.sonos.statusOf(1, true, false);
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            relay.rig.sonos.statusChanged(1);
            reports(relay, TransportState.STOPPED);
            relay.rig.sonos.publish(Topologies.groups(90, new int[] {1}, new int[] {2}));
            relay.rig.sonos.clearCalls();

            after(relay, 11);
            after(relay, 60);

            assertThat(started(relay)).containsExactly(BACK);
        }
    }
}
