package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.PauseSteps.FIVE;
import static org.gregochr.home.sonos.command.PauseSteps.NANO;
import static org.gregochr.home.sonos.command.PauseSteps.THIRTY;
import static org.gregochr.home.sonos.command.PauseSteps.outcome;
import static org.gregochr.home.sonos.command.PauseSteps.own;
import static org.gregochr.home.sonos.command.PauseSteps.send;
import static org.gregochr.home.sonos.command.PauseSteps.transport;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A pause that waits for a lock: in pieces, looking between them for a later wish, until 30 s after it was accepted,
 * and then with the whole call limit for what it sends, the retry after a refusal included.
 */
class PauseLockWaitTest {

    /**
     * The pause has waited 10 s and waits for the coordinator's lock, which another thread holds throughout. A play
     * accepted now, behind it in its own queue or on a member's, ends the pause without the lock being freed.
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
            CheckedExecutor.Parked held;
            try (HeldLock lock = new HeldLock(rig.locks,
                    (locks, deadline, body) -> locks.underCoordinator(RelayScript.player(1), deadline, body))) {
                taken.release();
                Eventually.await("the pause to wait for the lock",
                    () -> rig.locks.probe().coordinatorQueueLength(RelayScript.player(1)) == 1);
                // Held back until the lock is free, so that its own 5 s wait for it never runs against the pause's 1 s.
                held = rig.checks.parkNextOn(rig.room(later).path());
                play = send(rig, later, Action.PLAY);

                assertThat(own(rig, pause)).isEqualTo(new Outcome.Superseded(play));
                assertThat(transport(rig)).isEmpty();
            }
            held.release();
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

    /** The first piece ends one tick past the relative limit, counted from acceptance; T is its first wait. */
    @ParameterizedTest
    @CsvSource({"0, 5000000001", "2, 3000000001", "5, 1", "10, 1000000000"})
    void theFirstPieceOfALockWaitEndsJustPastTheRelativeLimit(long waited, long piece) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked taken = rig.checks.parkNextOn(rig.room(1).path());
            CommandId pause = send(rig, 1, Action.PAUSE);
            taken.awaitEntered();
            rig.clock.advance(Duration.ofSeconds(waited));
            List<Long> waits = new CopyOnWriteArrayList<>();
            rig.locks.onWait(waits::add);
            taken.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(waits).first().isEqualTo(piece);
        }
    }

    /**
     * A play is accepted half a second after a pause, which reaches a held lock 4 s after its own acceptance. The
     * clock is then moved on by exactly the time the pause asks to wait, as if that had passed: the pause gives way,
     * and the play is still young enough to run. A first piece that ran on past the limit would leave the play stale,
     * and the last press lost.
     */
    @Test
    void aPlayPressedJustAfterAPauseStillRunsWhenThePauseGivesWayToIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked taken = rig.checks.parkNextOn(rig.room(1).path());
            CommandId pause = send(rig, 1, Action.PAUSE);
            taken.awaitEntered();
            rig.clock.advance(Duration.ofMillis(500));
            CommandId play = send(rig, 1, Action.PLAY);
            rig.clock.advance(Duration.ofMillis(3500));
            AtomicInteger waits = new AtomicInteger();
            try (HeldLock lock = new HeldLock(rig.locks,
                    (locks, deadline, body) -> locks.underCoordinator(RelayScript.player(1), deadline, body))) {
                // The pause's first wait is for T, which is free, and its second for the coordinator's lock.
                rig.locks.onWait(nanos -> {
                    if (waits.incrementAndGet() == 2) {
                        rig.clock.advance(Duration.ofNanos(nanos));
                    }
                });
                taken.release();

                assertThat(own(rig, pause)).isEqualTo(new Outcome.Superseded(play));
            }
            assertThat(outcome(rig, play)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(transport(rig)).containsExactly("play(1)");
        }
    }

    /** The lock comes free 29 s after the run began, with 1 s of the command's own time left. */
    @Test
    void aPauseSentAtTheEndOfItsWaitStillHasTheWholeCallLimit() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CheckedExecutor.Parked taken = rig.checks.parkNextOn(rig.room(1).path());
            CommandId pause = send(rig, 1, Action.PAUSE);
            taken.awaitEntered();
            rig.clock.advance(Duration.ofSeconds(29));
            taken.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(callTimes(rig, "pause(1)")).containsExactly(FIVE);
        }
    }

    /** A late pause is refused by the old coordinator after its call took the command past its own deadline. */
    @Test
    void theRetryOfALatePauseStillHasTimeToReadAndSend() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            refusedAndMoved(rig);
            rig.sonos.onCall(call -> {
                if ("pause(1)".equals(call)) {
                    rig.clock.advance(FIVE);
                }
            });
            CheckedExecutor.Parked taken = rig.checks.parkNextOn(rig.room(2).path());
            CommandId pause = send(rig, 2, Action.PAUSE);
            taken.awaitEntered();
            rig.clock.advance(Duration.ofSeconds(29));
            taken.release();

            assertThat(outcome(rig, pause)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(callTimes(rig, "readTopology(2)")).isNotEmpty().containsOnly(FIVE);
            assertThat(callTimes(rig, "pause(2)")).containsExactly(FIVE);
        }
    }

    /** The time each such call was given, measured now: the clock must not have moved since the calls. */
    private static List<Duration> callTimes(SonosRig rig, String text) {
        return rig.sonos.callsWithDeadlines().stream().filter(call -> call.text().equals(text))
            .map(call -> call.deadline().remaining()).toList();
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

                // The retry's lock wait is 5 s of real time, so this waits longer than mutation testing's patience.
                Eventually.await("the retry's lock wait to run out", TestPatience.SOCKET,
                    () -> rig.queues.status(pause).orElseThrow().phase() == CommandStatus.Phase.FINAL);

                assertThat(problem(rig.outcomeOf(pause)).extensions()).containsEntry("reason", "lock-wait");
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
