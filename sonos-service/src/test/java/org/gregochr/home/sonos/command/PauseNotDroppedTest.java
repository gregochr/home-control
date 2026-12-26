package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.command.PauseSteps.FIVE;
import static org.gregochr.home.sonos.command.PauseSteps.NANO;
import static org.gregochr.home.sonos.command.PauseSteps.THIRTY;
import static org.gregochr.home.sonos.command.PauseSteps.busy;
import static org.gregochr.home.sonos.command.PauseSteps.key;
import static org.gregochr.home.sonos.command.PauseSteps.outcome;
import static org.gregochr.home.sonos.command.PauseSteps.send;
import static org.gregochr.home.sonos.command.PauseSteps.transport;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A pause may wait 30 s, not 5 s, and one that has waited more than 5 s gives way to a later play, play-or-pause,
 * favourite, stream or item for its group. Time is manual: the rig's ticker follows its clock, a command is made to
 * wait by parking the one ahead of it (or itself, once taken), and locks are held from another thread until the test
 * lets go.
 */
class PauseNotDroppedTest {

    @ParameterizedTest
    @CsvSource({"0, true", "1, false"})
    void aPauseGoesStaleAfterThirtySecondsInItsQueue(long past, boolean runs) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);

            rig.clock.advance(THIRTY.plusNanos(past));
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(runs ? new Outcome.Succeeded(false, null)
                : new Outcome.DroppedStale());
            assertThat(transport(rig)).isEqualTo(runs ? List.of("pause(1)") : List.of());
        }
    }

    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"PLAY", "PLAYPAUSE", "NEXT", "PREVIOUS"})
    void everyOtherTransportCommandStillGoesStaleAfterFiveSeconds(Action action) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId command = send(rig, 1, action);

            rig.clock.advance(FIVE.plus(NANO));
            ahead.release();

            assertThat(outcome(rig, command)).isEqualTo(new Outcome.DroppedStale());
            assertThat(transport(rig)).isEmpty();
        }
    }

    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"PLAY", "PAUSE", "PLAYPAUSE", "NEXT", "PREVIOUS"})
    void eachStillRunsAtExactlyFiveSeconds(Action action) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId command = send(rig, 1, action);

            rig.clock.advance(FIVE);
            ahead.release();

            assertThat(outcome(rig, command)).isEqualTo(new Outcome.Succeeded(false, null));
        }
    }

    @Test
    void aPauseSentWhileASlowPlayRunsIsNotLost() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            var slow = rig.sonos.hold(Step.PLAY, 1);
            send(rig, 1, Action.PLAY);
            Eventually.await("the play to be sent", () -> rig.sonos.calls().contains("play(1)"));
            CommandId pause = send(rig, 1, Action.PAUSE);

            rig.clock.advance(Duration.ofSeconds(20));
            slow.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(transport(rig)).containsExactly("play(1)", "pause(1)");
        }
    }

    /** The pause waits {@code waited} behind a volume set, and {@code later} is accepted just before it runs. */
    @ParameterizedTest
    @CsvSource({"5000000000, pause(1) play(1), false", "5000000001, play(1), true"})
    void aPauseGivesWayToALaterPlayOnlyOnceItHasWaitedMoreThanFiveSeconds(long nanos, String calls,
                                                                         boolean superseded) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);
            rig.clock.advance(Duration.ofNanos(nanos));
            CommandId play = send(rig, 1, Action.PLAY);
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(superseded ? new Outcome.Superseded(play)
                : new Outcome.Succeeded(false, null));
            assertThat(outcome(rig, play)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(transport(rig)).containsExactly(calls.split(" "));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "play, 1, 1", "playpause, 1, 1", "favourite, 1, 1", "stream, 1, 1", "item, 1, 1",
        "play, 1, 2", "playpause, 1, 2", "favourite, 1, 2", "stream, 1, 2", "item, 1, 2",
        "play, 2, 1", "favourite, 2, 1", "stream, 2, 2", "item, 2, 1"})
    void everyKindOfLaterPlayCountsFromAnyRoomOfTheGroup(String kind, int paused, int later) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.grouped(1, 2), false)) {
            SonosRig rig = relay.rig;
            CheckedExecutor.Parked ahead = busy(rig, paused);
            CommandId pause = send(rig, paused, Action.PAUSE);
            rig.clock.advance(FIVE.plus(NANO));
            CommandId wish = wish(relay, kind, later);
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Superseded(wish));
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("pause("));
        }
    }

    private static CommandId wish(RelayRig relay, String kind, int player) {
        String room = key(relay.rig, player);
        return switch (kind) {
            case "play" -> relay.commands.transport(room, Action.PLAY, "test");
            case "playpause" -> relay.commands.transport(room, Action.PLAYPAUSE, "test");
            case "favourite" -> relay.commands.favourite(room, RelayRig.ALIAS, null, "test");
            case "item" -> relay.commands.item(room,
                Bodies.json("{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1\"}}"),
                "test");
            default -> relay.commands.stream(room,
                Bodies.json("{\"url\":\"http://stream.example.com/a.mp3\",\"title\":\"A\"}"), "test");
        };
    }

    @Test
    void aPlayThatNamesAMemberOfThePausedGroupCounts() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2, 3), false)) {
            SonosRig rig = relay.rig;
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);
            rig.clock.advance(FIVE.plus(NANO));
            CommandId wish = relay.commands.stream(key(rig, 3), Bodies.json("{\"url\":"
                + "\"http://stream.example.com/a.mp3\",\"title\":\"A\",\"members\":[\"" + key(rig, 1) + "\"]}"),
                "test");
            outcome(rig, wish);
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Superseded(wish));
        }
    }

    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"PAUSE", "NEXT", "PREVIOUS"})
    void otherLaterCommandsDoNotOvertakeAPause(Action action) throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);
            rig.clock.advance(FIVE.plus(NANO));
            outcome(rig, send(rig, 2, action));
            rig.commands.volumeStep(key(rig, 2), VolumeStepSpec.Direction.UP, SonosRig.CLIENT);
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
        }
    }

    @Test
    void aPlayAcceptedBeforeThePauseDoesNotOvertakeIt() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            outcome(rig, send(rig, 2, Action.PLAY));
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);
            rig.clock.advance(FIVE.plus(NANO));
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(transport(rig)).containsExactly("play(1)", "pause(1)");
        }
    }

    @Test
    void aLaterPlayInAnotherGroupDoesNotCount() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);
            rig.clock.advance(FIVE.plus(NANO));
            outcome(rig, send(rig, 2, Action.PLAY));
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
        }
    }

    @Test
    void aRefusedLaterPlayDoesNotCount() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);
            rig.clock.advance(FIVE.plus(NANO));
            rig.sonos.statusOf(2, false, false);
            assertThatThrownBy(() -> send(rig, 2, Action.PLAY)).isInstanceOf(CommandRejectedException.class);
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
        }
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void theGroupIsTheOneTheRoomIsInWhenThePauseRuns(boolean joins) throws Exception {
        Topology apart = Topologies.of(2, 1, 2);
        Topology together = Topologies.grouped(3, 1, 2);
        try (SonosRig rig = joins ? SonosRig.of(1, 2) : SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);
            rig.clock.advance(FIVE.plus(NANO));
            CommandId play = send(rig, 2, Action.PLAY);
            outcome(rig, play);
            rig.sonos.publish(joins ? together : apart);
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(joins ? new Outcome.Superseded(play)
                : new Outcome.Succeeded(false, null));
        }
    }

    /** With no household to read the group from, the pause's own room still counts. */
    @Test
    void aPauseWhoseHouseholdWasLostWhileItWaitedStillGivesWayInItsOwnRoom() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked ahead = busy(rig, 1);
            CommandId pause = send(rig, 1, Action.PAUSE);
            rig.clock.advance(FIVE.plus(NANO));
            CommandId play = send(rig, 1, Action.PLAY);
            rig.sonos.setTopology(null);
            ahead.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Superseded(play));
        }
    }
}
