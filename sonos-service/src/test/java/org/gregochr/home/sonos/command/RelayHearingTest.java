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
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** What ends a silence, what does not, and what a silent room is left alone by (docs/STEP-11.md 3.5). */
class RelayHearingTest {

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

    @Test
    void aPlayInTheAppAfterAPauseRefusedAndAStopHeardEndsTheSilence() throws Exception {
        try (RelayRig relay = playing()) {
            relay.advance(Duration.ofSeconds(31));
            refused(relay, TransportSpec.Action.PAUSE);
            reports(relay, TransportState.STOPPED);
            relay.tick();

            reports(relay, TransportState.PLAYING);

            assertThat(silent(relay, 1)).isFalse();
        }
    }

    @Test
    void aPlayInTheAppAfterAPauseOfAStoppedRoomEndsTheSilenceAndAShutdownPlays() throws Exception {
        try (RelayRig relay = playing()) {
            relay.advance(Duration.ofSeconds(31));
            reports(relay, TransportState.STOPPED);
            press(relay, TransportSpec.Action.PAUSE);
            reports(relay, TransportState.PLAYING);
            assertThat(silent(relay, 1)).isFalse();
            relay.rig.sonos.clearCalls();

            relay.supervisor.giveBack(Duration.ofSeconds(5));
            relay.settle();

            assertThat(started(relay)).isNotEmpty();
        }
    }

    @Test
    void aPlayInTheAppBeatsAStopThatWasPressedBeforeADeckPlayWasSent() throws Exception {
        try (RelayRig relay = playing()) {
            Gate held = hold(relay);
            relay.commands.transport(key(relay, 1), TransportSpec.Action.PLAY, "test");
            reports(relay, TransportState.TRANSITIONING);
            reports(relay, TransportState.STOPPED);
            held.release();
            relay.settle();
            assertThat(silent(relay, 1)).isTrue();

            reports(relay, TransportState.PLAYING);

            assertThat(silent(relay, 1)).isFalse();
        }
    }

    @Test
    void aReportOfPlayingFromBeforeOurPauseWasHeardEndsNothing() throws Exception {
        try (RelayRig relay = playing()) {
            reports(relay, TransportState.STOPPED);
            reports(relay, TransportState.TRANSITIONING);
            press(relay, TransportSpec.Action.PAUSE);

            reports(relay, TransportState.PLAYING);
            assertThat(silent(relay, 1)).isTrue();

            reports(relay, TransportState.PAUSED);
            reports(relay, TransportState.PLAYING);
            assertThat(silent(relay, 1)).isFalse();
        }
    }

    @Test
    void aPlayOfOursNotYetSeenDoesNotEndThePauseThatFollowedIt() throws Exception {
        try (RelayRig relay = playing()) {
            reports(relay, TransportState.STOPPED);
            press(relay, TransportSpec.Action.PLAY);
            press(relay, TransportSpec.Action.PAUSE);

            reports(relay, TransportState.PLAYING);

            assertThat(silent(relay, 1)).isTrue();
        }
    }

    @Test
    void aPlayInTheAppAfterThePauseWasSeenToTakeEffectEndsItThoughAnEarlierPlayWasNeverSeen() throws Exception {
        try (RelayRig relay = playing()) {
            reports(relay, TransportState.STOPPED);
            press(relay, TransportSpec.Action.PLAY);
            press(relay, TransportSpec.Action.PAUSE);
            reports(relay, TransportState.PAUSED);

            reports(relay, TransportState.PLAYING);

            assertThat(silent(relay, 1)).isFalse();
        }
    }

    @Test
    void whatWasPlayingBeforeThePlaysOwnCallWentOutIsNotItsMusic() throws Exception {
        try (RelayRig relay = playing()) {
            Gate held = hold(relay);
            relay.commands.transport(key(relay, 1), TransportSpec.Action.PLAY, "test");
            reports(relay, TransportState.PLAYING);

            assertThat(relay.counts.intents.of(RelayScript.player(1))).map(Intents.Held::seen).contains(false);
            held.release();
            relay.settle();
            reports(relay, TransportState.PLAYING);
            assertThat(relay.counts.intents.of(RelayScript.player(1))).map(Intents.Held::seen).contains(true);
        }
    }

    @Test
    void aSpeakerThatPlayedAllAlongThroughASpellOutOfReachEndsNoPause() throws Exception {
        try (RelayRig relay = playing()) {
            refused(relay, TransportSpec.Action.PAUSE);

            reports(relay, TransportState.PLAYING);

            assertThat(silent(relay, 1)).isTrue();
        }
    }

    @Test
    void aRebufferAfterAPauseThatExpiredEndsNothing() throws Exception {
        try (RelayRig relay = playing()) {
            Gate held = hold(relay);
            relay.commands.transport(key(relay, 1), TransportSpec.Action.PAUSE, "test");
            relay.advance(Duration.ofMinutes(2));
            held.release();
            relay.settle();

            reports(relay, TransportState.TRANSITIONING);
            reports(relay, TransportState.PLAYING);

            assertThat(silent(relay, 1)).isTrue();
        }
    }

    @Test
    void aRoomPausedThenJoinedToAnothersMusicTakesItsRecordAndKeepsItOnLeaving() throws Exception {
        try (RelayRig relay = playing()) {
            relay.commands.transport(key(relay, 2), TransportSpec.Action.PAUSE, "test");
            relay.settle();
            assertThat(silent(relay, 2)).isTrue();

            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            assertThat(silent(relay, 2)).isFalse();
            relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));

            assertThat(silent(relay, 2)).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"reported before the grouping", "reported after it"})
    void aCoordinatorThatLeavesAndStopsDoesNotSilenceTheRoomsThatPlayOn(String when) throws Exception {
        try (RelayRig relay = playing()) {
            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            reports(relay, TransportState.TRANSITIONING);
            reports(relay, TransportState.STOPPED);
            assertThat(silent(relay, 2)).isTrue();

            if ("reported before the grouping".equals(when)) {
                relay.shows(2, TransportState.PLAYING, relay.relayUri());
                relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
            } else {
                relay.rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2}));
                relay.shows(2, TransportState.PLAYING, relay.relayUri());
            }

            assertThat(silent(relay, 2)).isFalse();
            assertThat(silent(relay, 1)).isTrue();
        }
    }
}
