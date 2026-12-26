package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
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
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A pause may wait 30 s, not 5 s, and one that has waited more than 5 s gives way to a later play, play-or-pause,
 * favourite or stream for its group. Time is manual: the rig's ticker follows its clock, a command is made to wait by
 * parking the one ahead of it (or itself, once taken), and locks are held from another thread until the test lets go.
 */
class PauseNotDroppedTest {

    private static final Duration FIVE = Duration.ofSeconds(5);
    private static final Duration THIRTY = Duration.ofSeconds(30);
    private static final Duration NANO = Duration.ofNanos(1);

    private static String key(SonosRig rig, int player) {
        return rig.room(player).path().substring("rooms/".length());
    }

    private static CommandId send(SonosRig rig, int player, Action action) {
        return rig.commands.transport(key(rig, player), action, SonosRig.CLIENT);
    }

    /** Holds the room's queue with a volume set, which is never stale, until released. */
    private static CheckedExecutor.Parked busy(SonosRig rig, int player) throws InterruptedException {
        CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(player).path());
        rig.queues.enqueue(rig.room(player), new SetVolumeSpec(10, 60), SonosRig.CLIENT);
        parked.awaitEntered();
        return parked;
    }

    /** The command's own outcome, once final. An await alone would follow a superseded one to the later command. */
    private static Outcome outcome(SonosRig rig, CommandId id) throws Exception {
        rig.await(id);
        // An await can answer before the queue has published that the command left it, so wait for that too.
        return own(rig, id);
    }

    /** The command's own outcome as soon as it has one, whether or not the command it names has finished. */
    private static Outcome own(SonosRig rig, CommandId id) {
        Eventually.await("the command to be final",
            () -> rig.queues.status(id).orElseThrow().phase() == CommandStatus.Phase.FINAL);
        return rig.outcomeOf(id);
    }

    private static List<String> transport(SonosRig rig) {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("play(") || call.startsWith("pause(")
            || call.startsWith("next(") || call.startsWith("previous(") || call.startsWith("transportInfo("))
            .toList();
    }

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
        "play, 1, 1", "playpause, 1, 1", "favourite, 1, 1", "stream, 1, 1",
        "play, 1, 2", "playpause, 1, 2", "favourite, 1, 2", "stream, 1, 2",
        "play, 2, 1", "favourite, 2, 1", "stream, 2, 2"})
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

    /**
     * The pause has waited 10 s and waits for the coordinator's lock, which another thread holds throughout. A play
     * accepted now, behind it in its own queue or on a member's, ends the pause without the lock being freed. The play
     * then has only its own 5 s for that lock, so a pause that sat out its wait would cost the play too.
     */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void aPauseWaitingForALockLeavesWhenALaterPlayArrives(int later) throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            CheckedExecutor.Parked taken = rig.checks.parkNextOn(rig.room(1).path());
            CommandId pause = send(rig, 1, Action.PAUSE);
            taken.awaitEntered();
            rig.clock.advance(Duration.ofSeconds(10));
            CommandId play;
            try (HeldLock lock = new HeldLock(rig.locks,
                    (locks, deadline, body) -> locks.underCoordinator(RelayScript.player(1), deadline, body))) {
                taken.release();
                Eventually.await("the pause to wait for the lock",
                    () -> rig.locks.probe().coordinatorQueueLength(RelayScript.player(1)) == 1);
                play = send(rig, later, Action.PLAY);

                assertThat(own(rig, pause)).isEqualTo(new Outcome.Superseded(play));
                assertThat(transport(rig)).isEmpty();
            }
            assertThat(outcome(rig, play)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(transport(rig)).containsExactly("play(1)");
        }
    }

    @Test
    void aPauseWaitsForALockPastTheRelativeLimitAndIsThenSent() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked taken = rig.checks.parkNextOn(rig.room(1).path());
            CommandId pause = send(rig, 1, Action.PAUSE);
            taken.awaitEntered();
            rig.clock.advance(Duration.ofSeconds(10));
            AtomicInteger waits = new AtomicInteger();
            try (HeldLock lock = new HeldLock(rig.locks,
                    (locks, deadline, body) -> locks.underCoordinator(RelayScript.player(1), deadline, body))) {
                rig.locks.onWait(nanos -> waits.incrementAndGet());
                taken.release();
                // Each piece waits for T and then C: a third wait is the second piece, begun as the first ran out.
                Eventually.await("a second piece of the wait", () -> waits.get() >= 3);
            }

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(transport(rig)).containsExactly("pause(1)");
        }
    }

    /** The first piece runs to a second past the relative limit, counted from acceptance; T is its first wait. */
    @ParameterizedTest
    @CsvSource({"0, 6", "2, 4", "10, 1"})
    void theFirstPieceOfALockWaitReachesASecondPastTheRelativeLimit(long waited, long piece) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked taken = rig.checks.parkNextOn(rig.room(1).path());
            CommandId pause = send(rig, 1, Action.PAUSE);
            taken.awaitEntered();
            rig.clock.advance(Duration.ofSeconds(waited));
            List<Long> waits = new CopyOnWriteArrayList<>();
            rig.locks.onWait(waits::add);
            taken.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(waits).first().isEqualTo(Duration.ofSeconds(piece).toNanos());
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

    @Test
    void theWaitForALockEndsThirtySecondsAfterThePauseWasAccepted() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked taken = rig.checks.parkNextOn(rig.room(1).path());
            CommandId pause = send(rig, 1, Action.PAUSE);
            taken.awaitEntered();
            rig.clock.advance(Duration.ofSeconds(10));
            try (HeldLock lock = new HeldLock(rig.locks,
                    (locks, deadline, body) -> locks.underCoordinator(RelayScript.player(1), deadline, body))) {
                taken.release();
                Eventually.await("the pause to wait for the lock",
                    () -> rig.locks.probe().coordinatorQueueLength(RelayScript.player(1)) == 1);
                rig.clock.advance(Duration.ofSeconds(20));

                assertThat(problem(own(rig, pause)).extensions()).containsEntry("reason", "lock-wait");
                assertThat(transport(rig)).isEmpty();
            }
        }
    }

    /** The pause is refused by the old coordinator; by the time it tries the new one, a play has been accepted. */
    @Test
    void theRetryAfterARefusalGivesWayTooAndSendsNoSecondPause() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            refusedAndMoved(rig);
            AtomicReference<CommandId> play = new AtomicReference<>();
            rig.sonos.onCall(call -> {
                if ("pause(1)".equals(call)) {
                    rig.clock.advance(FIVE.plus(NANO));
                    play.set(send(rig, 1, Action.PLAY));
                }
            });

            CommandId pause = send(rig, 2, Action.PAUSE);

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Superseded(play.get()));
            assertThat(transport(rig)).doesNotContain("pause(2)");
        }
    }

    /** A lock wait that runs out after something was sent ends the command: the pause is not sent from the start. */
    @Test
    void aRetryThatCannotGetItsLockFailsWithoutSendingAgain() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            refusedAndMoved(rig);
            rig.sonos.onCall(call -> {
                if ("pause(1)".equals(call)) {
                    rig.clock.advance(THIRTY.minusMillis(1));
                }
            });
            try (HeldLock lock = new HeldLock(rig.locks,
                    (locks, deadline, body) -> locks.underCoordinator(RelayScript.player(2), deadline, body))) {
                CommandId pause = send(rig, 2, Action.PAUSE);

                assertThat(problem(own(rig, pause)).extensions()).containsEntry("reason", "lock-wait");
                assertThat(transport(rig)).containsExactly("pause(1)");
            }
        }
    }

    private static void refusedAndMoved(SonosRig rig) {
        rig.sonos.failNext(Step.PAUSE, 1, new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
            Step.PAUSE));
        Topology moved = Topologies.grouped(2, 2, 1);
        rig.sonos.readsAnswer(new CallResult.Ok<>(moved));
        rig.sonos.readsAnswer(new CallResult.Ok<>(moved));
    }
}
