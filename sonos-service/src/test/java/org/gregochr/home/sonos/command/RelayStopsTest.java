package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.after;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.moved;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.report;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reports;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Stops, starts and toggles seen or pressed (docs/STEP-11.md 3.5). */
class RelayStopsTest {

    private static List<String> started(RelayRig relay) {
        return relay.loads().stream().filter(load -> load.endsWith(",play)")).toList();
    }

    private static void press(RelayRig relay, TransportSpec.Action action) {
        relay.commands.transport(key(relay, 1), action, "test");
    }

    private static boolean silent(RelayRig relay) {
        return relay.counts.silent(RelayScript.player(1));
    }

    private static RelayRig playing() throws Exception {
        RelayRig relay = moved(true, false);
        reports(relay, TransportState.PLAYING);
        after(relay, 6);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** The station goes silent on a speaker that was playing it. */
    private static void stationFails(RelayRig relay) throws Exception {
        relay.stations.getFirst().listening(true);
        relay.stations.getFirst().silence = Duration.ofSeconds(10);
        reports(relay, TransportState.TRANSITIONING);
        relay.rig.sonos.clearCalls();
        after(relay, 1);
        after(relay, 9);
    }

    @ParameterizedTest
    @ValueSource(strings = {"app", "deck"})
    void anOldStopIsEndedByAPlayInTheApp(String paused) throws Exception {
        try (RelayRig relay = playing()) {
            relay.advance(Duration.ofSeconds(31));
            if ("deck".equals(paused)) {
                press(relay, TransportSpec.Action.PAUSE);
                relay.settle();
            }
            reports(relay, TransportState.STOPPED);
            assertThat(silent(relay)).isTrue();
            relay.advance(Duration.ofHours(1));
            reports(relay, TransportState.PLAYING);
            assertThat(silent(relay)).isFalse();

            stationFails(relay);

            assertThat(started(relay)).isNotEmpty();
        }
    }

    @Test
    void aPlayReportedBeforeThePauseWasCarriedOutDoesNotEndIt() throws Exception {
        try (RelayRig relay = playing()) {
            reports(relay, TransportState.TRANSITIONING);
            Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
            relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
            held.awaitEntered();
            press(relay, TransportSpec.Action.PAUSE);

            reports(relay, TransportState.PLAYING);
            held.release();
            relay.settle();

            assertThat(silent(relay)).isTrue();
        }
    }

    @Test
    void aPauseThatExpiresUnrunIsStillSilenceAnHourOn() throws Exception {
        try (RelayRig relay = playing()) {
            Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
            relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
            held.awaitEntered();
            press(relay, TransportSpec.Action.PAUSE);
            relay.advance(Duration.ofMinutes(2));
            held.release();
            relay.settle();
            relay.advance(Duration.ofHours(1));

            stationFails(relay);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aSecondToggleBeforeTheFirstHasRunGoesByWhatTheFirstAsks() throws Exception {
        try (RelayRig relay = playing()) {
            Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
            relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
            held.awaitEntered();
            press(relay, TransportSpec.Action.PLAYPAUSE);
            assertThat(silent(relay)).isTrue();
            press(relay, TransportSpec.Action.PLAYPAUSE);
            assertThat(silent(relay)).isFalse();
            held.release();
            relay.settle();
        }
    }

    @Test
    void aToggleThatSendsTheOtherOneCountsAsWhatItSent() throws Exception {
        try (RelayRig relay = playing()) {
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);

            press(relay, TransportSpec.Action.PLAYPAUSE);
            relay.settle();

            assertThat(silent(relay)).isFalse();
        }
    }

    @Test
    void aToggleRefusedWhileShownStoppedLeavesTheRecoveryGoingOn() throws Exception {
        try (RelayRig relay = playing()) {
            reports(relay, TransportState.STOPPED);
            relay.rig.sonos.statusOf(1, false, false);
            relay.rig.sonos.statusChanged(1);
            assertThatThrownBy(() -> press(relay, TransportSpec.Action.PLAYPAUSE))
                .isInstanceOf(CommandRejectedException.class);

            assertThat(silent(relay)).isFalse();
        }
    }

    /** A room on the relay whose person has just pressed play again, and whose music has not been seen. */
    private static RelayRig pressedAgain() throws Exception {
        RelayRig relay = moved(true, false);
        relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
        relay.settle();
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static void startsThenStops(RelayRig relay) {
        reports(relay, TransportState.TRANSITIONING);
        reports(relay, TransportState.STOPPED);
        relay.rig.sonos.transportOf(1, TransportState.STOPPED);
    }

    @Test
    void aStopSoonAfterAPlayNeverSeenPlayingIsUndoneOnce() throws Exception {
        try (RelayRig relay = pressedAgain()) {
            relay.advance(Duration.ofSeconds(5));
            startsThenStops(relay);
            after(relay, 6);
            assertThat(started(relay)).hasSize(1);
            relay.rig.sonos.clearCalls();

            startsThenStops(relay);
            after(relay, 11);
            after(relay, 60);

            assertThat(started(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"seen playing", "31 s after"})
    void aStopOfMusicSeenPlayingOrLongAfterThePlayStays(String when) throws Exception {
        try (RelayRig relay = pressedAgain()) {
            if ("seen playing".equals(when)) {
                reports(relay, TransportState.PLAYING);
                relay.advance(Duration.ofSeconds(5));
            } else {
                relay.advance(Duration.ofSeconds(31));
            }
            startsThenStops(relay);

            after(relay, 11);
            after(relay, 60);

            assertThat(started(relay)).isEmpty();
            assertThat(silent(relay)).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"TRANSITIONING", "STOPPED", "unreadable"})
    void theFirstStopAfterAMoveWithNoneSeenIsJudgedByReadingTheSpeaker(String read) throws Exception {
        try (RelayRig relay = moved(true, false)) {
            if ("unreadable".equals(read)) {
                relay.rig.sonos.failNext(Step.TRANSPORT_INFO, 1,
                    new CallResult.TimedOut<>(Step.TRANSPORT_INFO));
            } else {
                relay.rig.sonos.transportOf(1, TransportState.valueOf(read));
            }
            relay.rig.sonos.clearCalls();
            report(relay, 1, TransportState.STOPPED, relay.rig.sonos.mediaNow(1));

            relay.tick();

            assertThat(silent(relay)).isEqualTo(!"TRANSITIONING".equals(read));
        }
    }

    @Test
    void aMembersStopIsNobodys() throws Exception {
        try (RelayRig relay = moved(true, true)) {
            report(relay, 2, TransportState.TRANSITIONING, relay.rig.sonos.mediaNow(1));
            report(relay, 2, TransportState.STOPPED, relay.rig.sonos.mediaNow(1));

            assertThat(relay.counts.silent(RelayScript.player(2))).isFalse();
        }
    }

    @Test
    void aRoomUngroupedSoonAfterAPressIsNotStartedByIt() throws Exception {
        try (RelayRig relay = moved(true, true)) {
            relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
            relay.settle();
            String media = relay.rig.sonos.mediaNow(1);
            press(relay, TransportSpec.Action.PLAY);
            relay.settle();
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {1}, new int[] {2}));
            relay.rig.sonos.loadedOf(2, media, null);
            relay.shows(2, TransportState.STOPPED, media);
            relay.rig.sonos.clearCalls();

            after(relay, 11);
            after(relay, 60);

            assertThat(started(relay)).noneMatch(load -> load.startsWith("load(2,"));
        }
    }

    @Test
    void shutdownHandsBackARoomToldToBeSilentWithoutPlayingIt() throws Exception {
        try (RelayRig relay = playing()) {
            relay.rig.sonos.statusOf(1, false, false);
            relay.rig.sonos.statusChanged(1);
            assertThatThrownBy(() -> press(relay, TransportSpec.Action.PAUSE))
                .isInstanceOf(CommandRejectedException.class);
            relay.rig.sonos.statusOf(1, true, false);
            relay.rig.sonos.statusChanged(1);
            relay.rig.sonos.clearCalls();

            relay.supervisor.giveBack(Duration.ofSeconds(2));
            relay.settle();

            assertThat(relay.loads()).isNotEmpty();
            assertThat(started(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, true"})
    void aStopTwoSecondsAfterAMoveIsOursOnlyIfTheSpeakerNeverConnected(boolean connected, boolean back)
        throws Exception {
        try (RelayRig relay = moved(connected, false)) {
            relay.advance(Duration.ofSeconds(2));
            reports(relay, TransportState.STOPPED);

            after(relay, 9);

            assertThat(started(relay).isEmpty()).isEqualTo(!back);
            assertThat(silent(relay)).isEqualTo(!back);
        }
    }

    @Test
    void aDeckPauseBeforeTheSpeakerConnectsStillWins() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            relay.advance(Duration.ofSeconds(2));
            press(relay, TransportSpec.Action.PAUSE);
            relay.settle();
            reports(relay, TransportState.STOPPED);

            after(relay, 9);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aStopWhileAnotherRoomsSpeakerHasConnectedToTheStationSinceIsLeftAlone() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            FakeStation station = relay.stations.getFirst();
            station.connectedFrom(relay.rig.sonos.topology().orElseThrow()
                .speakersWith(RelayScript.player(2)).iterator().next());
            relay.advance(Duration.ofSeconds(2));
            reports(relay, TransportState.STOPPED);

            after(relay, 9);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aSpeakerThatNeverConnectedIsGivenItsMusicBackOnce() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            relay.advance(Duration.ofSeconds(2));
            reports(relay, TransportState.STOPPED);
            after(relay, 9);
            assertThat(started(relay)).hasSize(1);
            relay.rig.sonos.clearCalls();

            reports(relay, TransportState.STOPPED);
            after(relay, 11);
            after(relay, 60);

            assertThat(started(relay)).isEmpty();
        }
    }
}
