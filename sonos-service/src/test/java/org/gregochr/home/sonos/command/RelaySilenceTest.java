package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.after;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.moved;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.owed;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.ramp;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.report;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reports;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Silence and music, and which stops are someone's (docs/STEP-11.md 3.5). */
class RelaySilenceTest {

    private static final CallResult.TimedOut<Void> LOST = new CallResult.TimedOut<>(Step.PLAY);
    private static final CallResult.TimedOut<Void> LOST_URI = new CallResult.TimedOut<>(Step.SET_URI);
    private static final CallResult.Refused<Void> REFUSED = new CallResult.Refused<>(
        Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800, Step.PLAY);
    private static final String BACK = "load(1,own,play)";

    private static List<String> started(RelayRig relay) {
        return relay.loads().stream().filter(load -> load.endsWith(",play)")).toList();
    }

    private static void press(RelayRig relay, TransportSpec.Action action) {
        relay.commands.transport(key(relay, 1), action, "test");
    }

    private static void minutes(RelayRig relay, int count) throws Exception {
        for (int minute = 0; minute < count; minute++) {
            after(relay, 60);
        }
    }

    /** A room on the relay that has been heard playing, and whose connection check is over. */
    private static RelayRig playing() throws Exception {
        RelayRig relay = moved(true, false);
        reports(relay, TransportState.PLAYING);
        after(relay, 6);
        return relay;
    }

    /** A room heard playing whose station has since gone silent, and which has stopped. */
    private static RelayRig dead() throws Exception {
        RelayRig relay = playing();
        relay.stations.getFirst().silence = Duration.ofSeconds(30);
        reports(relay, TransportState.STOPPED);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** A room heard playing whose station has since gone silent, while the speaker is still waiting on it. */
    private static RelayRig silent() throws Exception {
        RelayRig relay = playing();
        relay.stations.getFirst().listening(true);
        relay.stations.getFirst().silence = Duration.ofSeconds(10);
        reports(relay, TransportState.TRANSITIONING);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** A move that failed while the room went on playing the station's own address. */
    private static RelayRig moveFailed() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.ramping(1, 2));
        relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
        relay.playsDirectly(1);
        relay.rig.sonos.failNext(Step.SET_URI, 1, LOST_URI);
        relay.tick();
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static void offline(RelayRig relay, boolean online) {
        relay.rig.sonos.statusOf(1, online, false);
        relay.rig.sonos.statusChanged(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pressed", "paused and then pressed"})
    void aPlayPressedOnADeadStationGetsItsOwnAddressAfterTheWait(String how) throws Exception {
        try (RelayRig relay = dead()) {
            if (how.startsWith("paused")) {
                press(relay, TransportSpec.Action.PAUSE);
                relay.settle();
            }
            relay.rig.sonos.failNext(Step.PLAY, 1, REFUSED);
            press(relay, TransportSpec.Action.PLAY);
            relay.settle();
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            relay.rig.sonos.clearCalls();

            after(relay, 9);
            assertThat(relay.loads()).as("the press has its ten seconds").isEmpty();
            after(relay, 1);

            assertThat(started(relay)).containsExactly(BACK);
        }
    }

    @Test
    void aPauseAfterThePressLeavesTheRoomAlone() throws Exception {
        try (RelayRig relay = dead()) {
            press(relay, TransportSpec.Action.PLAY);
            relay.settle();
            press(relay, TransportSpec.Action.PAUSE);
            relay.settle();
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            relay.rig.sonos.clearCalls();

            minutes(relay, 11);

            assertThat(started(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"next", "a favourite"})
    void aSkipOrAPlayThatLoadsNothingLeavesTheWayBackAfterItsTenSeconds(String what) throws Exception {
        try (RelayRig relay = silent()) {
            if ("next".equals(what)) {
                relay.rig.sonos.failNext(Step.NEXT, 1, REFUSED);
                press(relay, TransportSpec.Action.NEXT);
                relay.settle();
            } else {
                relay.rig.sonos.favouritePlayIs(new CallResult.TimedOut<>(Step.BROWSE));
                relay.rig.runQueued(1, relay.spec());
            }
            relay.rig.sonos.clearCalls();

            after(relay, 9);
            assertThat(relay.loads()).as("the press has its ten seconds").isEmpty();
            after(relay, 1);

            assertThat(started(relay)).containsExactly(BACK);
        }
    }

    @Test
    void aPressStillToRunMakesTheRecoveryWait() throws Exception {
        try (RelayRig relay = dead()) {
            Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
            relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
            held.awaitEntered();
            press(relay, TransportSpec.Action.PLAY);
            relay.advance(Duration.ofSeconds(20));

            relay.supervisor.tick();

            assertThat(relay.loads()).isEmpty();
            held.release();
            relay.settle();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"refused pause", "refused pause, load failing", "fade", "fade, load failing"})
    void afterSilenceAQuietLoadNeverPlays(String how) throws Exception {
        try (RelayRig relay = moved(false, false)) {
            reports(relay, TransportState.TRANSITIONING);
            if (how.startsWith("fade")) {
                ramp(relay, 1, true);
                relay.settle();
                relay.advance(Duration.ofSeconds(2));
                relay.settle();
            } else {
                relay.rig.sonos.failNext(Step.PAUSE, 1, REFUSED);
                press(relay, TransportSpec.Action.PAUSE);
                relay.settle();
            }
            relay.rig.sonos.transportOf(1, TransportState.TRANSITIONING);
            if (how.endsWith("failing")) {
                relay.rig.sonos.failAlways(Step.SET_URI, 1, LOST_URI);
            }
            relay.rig.sonos.clearCalls();

            after(relay, 5);
            relay.rig.sonos.healAll();
            minutes(relay, 11);

            assertThat(started(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aReportOfWhatTheLoadReplacesIsNotTheLoadSeen(boolean playFails) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            relay.onNewStation = station -> station.connected = false;
            relay.playsDirectly(1);
            AtomicBoolean once = new AtomicBoolean(true);
            relay.rig.sonos.onCall(call -> {
                if (call.startsWith("load(1,relay") && once.getAndSet(false)) {
                    report(relay, 1, TransportState.PLAYING, RelayRig.URI);
                    report(relay, 1, TransportState.STOPPED, relay.relayUri());
                }
            });
            if (playFails) {
                relay.rig.sonos.failNext(Step.PLAY, 1, REFUSED);
            }

            relay.tick();
            if (!playFails) {
                relay.rig.sonos.transportOf(1, TransportState.STOPPED);
                after(relay, 5);
            }

            if (playFails) {
                assertThat(relay.rig.sonos.calls()).contains("play(1)");
            } else {
                assertThat(relay.loads()).contains(BACK);
            }
        }
    }

    @Test
    void aPauseThatExpiresUnrunIsSilenceAllTheSame() throws Exception {
        try (RelayRig relay = moved(false, false)) {
            reports(relay, TransportState.STOPPED);
            relay.advance(Duration.ofSeconds(5));
            Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
            relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
            held.awaitEntered();
            press(relay, TransportSpec.Action.PAUSE);
            relay.advance(Duration.ofSeconds(31));

            held.release();
            relay.settle();
            minutes(relay, 2);

            assertThat(started(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"31", "300"})
    void aStopTooLateAfterAMoveThatFailedIsLeftAlone(int seconds) throws Exception {
        try (RelayRig relay = moveFailed()) {
            relay.advance(Duration.ofSeconds(seconds));
            report(relay, 1, TransportState.STOPPED, RelayRig.URI);
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);

            relay.tick();
            minutes(relay, 2);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aQuickStopAfterAMoveThatFailedStaysAsTheRoomWasPlaying() throws Exception {
        try (RelayRig relay = moveFailed()) {
            relay.advance(Duration.ofSeconds(5));
            report(relay, 1, TransportState.STOPPED, RelayRig.URI);
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);

            after(relay, 5);
            minutes(relay, 3);

            assertThat(started(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"reported during the load", "reported after the read"})
    void theStopOurOwnLoadCausedDoesNotKeepTheMusicAway(String when) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            relay.playsDirectly(1);
            AtomicBoolean once = new AtomicBoolean(true);
            relay.rig.sonos.onCall(call -> {
                if ("reported during the load".equals(when) && call.startsWith("load(1,relay")
                        && once.getAndSet(false)) {
                    report(relay, 1, TransportState.STOPPED, relay.relayUri());
                }
            });
            for (int play = 0; play < 3; play++) {
                relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
            }
            relay.tick();
            relay.advance(Duration.ofSeconds(40));
            if (!"reported during the load".equals(when)) {
                report(relay, 1, TransportState.STOPPED, relay.relayUri());
            }
            relay.rig.sonos.clearCalls();

            relay.tick();
            minutes(relay, 2);

            assertThat(started(relay)).isNotEmpty();
        }
    }

    @Test
    void aLateReportOfOurOwnStopAfterALoadThatTookIsNotSomeones() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            relay.advance(Duration.ofSeconds(40));
            report(relay, 1, TransportState.STOPPED, relay.rig.sonos.mediaNow(1));
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);

            relay.tick();

            assertThat(relay.counts.silent(RelayScript.player(1))).isFalse();
        }
    }

    @Test
    void whatTheSpeakerReportsWhileOurLoadIsOutIsOurOwnDoing() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            relay.playsDirectly(1);
            for (int play = 0; play < 3; play++) {
                relay.rig.sonos.failNext(Step.PLAY, 1, LOST);
            }
            Gate load = relay.rig.sonos.hold(Step.SET_URI, 1);
            relay.supervisor.tick();
            load.awaitEntered();
            relay.advance(Duration.ofSeconds(31));
            report(relay, 1, TransportState.STOPPED, relay.relayUri());
            load.release();
            relay.settle();
            relay.rig.sonos.clearCalls();

            minutes(relay, 2);

            assertThat(started(relay)).isNotEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"TRANSITIONING, false, false", "TRANSITIONING, true, true"})
    void aStopAfterFortySecondsOfOpeningIsSomeonesUnlessTheSpeakerWasLostSince(TransportState before, boolean lost,
                                                                             boolean back) throws Exception {
        try (RelayRig relay = moved(true, false)) {
            reports(relay, before);
            if (lost) {
                offline(relay, false);
            }
            relay.advance(Duration.ofSeconds(40));
            if (lost) {
                offline(relay, true);
            }
            reports(relay, TransportState.STOPPED);
            relay.rig.sonos.clearCalls();

            relay.tick();
            minutes(relay, 2);

            assertThat(!started(relay).isEmpty()).isEqualTo(back);
        }
    }

    @ParameterizedTest
    @CsvSource({"599, false, true", "601, false, false", "60, true, false"})
    void anUnreachableSpeakerGetsItsOwedMusicBackForTenMinutesUnlessPauseWasPressed(int seconds, boolean paused,
                                                                             boolean back) throws Exception {
        try (RelayRig relay = owed(false)) {
            // The failed Play left it stopped, and it said so before it was lost.
            reports(relay, TransportState.STOPPED);
            offline(relay, false);
            if (paused) {
                assertThatThrownBy(() -> press(relay, TransportSpec.Action.PAUSE))
                    .isInstanceOf(CommandRejectedException.class);
            }
            relay.advance(Duration.ofSeconds(seconds));
            offline(relay, true);
            report(relay, 1, TransportState.STOPPED, relay.rig.sonos.mediaNow(1));
            relay.rig.sonos.clearCalls();

            relay.tick();

            assertThat(!started(relay).isEmpty()).isEqualTo(back);
        }
    }

    @Test
    void theStopUndoneBeforeARegroupIsStillThePlaysOnlyOneOnTheRoomThatTakesOver() throws Exception {
        try (RelayRig relay = moved(true, true)) {
            relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
            relay.settle();
            reports(relay, TransportState.TRANSITIONING);
            relay.advance(Duration.ofSeconds(3));
            reports(relay, TransportState.STOPPED);
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            relay.rig.sonos.failAlways(Step.PLAY, 1, LOST);
            relay.rig.sonos.clearCalls();
            after(relay, 5);
            assertThat(started(relay)).as("the quick stop, undone once").isNotEmpty();
            String held = relay.rig.sonos.mediaNow(1);
            relay.advance(Duration.ofSeconds(52));
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {2}, new int[] {1}));
            relay.shows(1, TransportState.PLAYING, RelayDebtRulesTest.QUEUE);
            relay.rig.sonos.loadedOf(2, held, null);
            relay.shows(2, TransportState.STOPPED, held);
            relay.rig.sonos.failAlways(Step.PLAY, 2, LOST);
            relay.rig.sonos.clearCalls();

            minutes(relay, 2);
            assertThat(started(relay)).as("the room that takes over is owed it").contains("load(2,own,play)");

            report(relay, 2, TransportState.TRANSITIONING, held);
            report(relay, 2, TransportState.STOPPED, held);
            relay.rig.sonos.transportOf(2, TransportState.STOPPED);
            relay.rig.sonos.healAll();
            relay.rig.sonos.clearCalls();
            minutes(relay, 3);

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aPlayStillToRunAtShutdownLeavesTheOwedRoomSilent() throws Exception {
        try (RelayRig relay = owed(false)) {
            relay.advance(Duration.ofSeconds(60));
            Gate held = relay.rig.sonos.hold(Step.SET_VOLUME, 1);
            relay.commands.setVolume(key(relay, 1), Bodies.json("{\"volume\":20}"), "test");
            held.awaitEntered();
            relay.rig.sonos.failNext(Step.PLAY, 1, REFUSED);
            press(relay, TransportSpec.Action.PLAY);

            relay.supervisor.giveBack(Duration.ofSeconds(2));
            held.release();
            relay.settle();

            assertThat(started(relay)).isEmpty();
        }
    }

    @Test
    void aPausedRoomGivenAFavouriteThroughTheRelayThatNeverReportsIsStillChecked() throws Exception {
        try (RelayRig relay = moved(true, false)) {
            reports(relay, TransportState.PAUSED);
            relay.rig.runQueued(1, relay.spec());
            relay.rig.sonos.transportOf(1, TransportState.STOPPED);
            relay.rig.sonos.clearCalls();

            after(relay, 10);

            assertThat(started(relay)).containsExactly(BACK);
        }
    }
}
