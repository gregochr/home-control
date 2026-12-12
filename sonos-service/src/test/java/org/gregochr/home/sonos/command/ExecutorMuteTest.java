package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.applied;
import static org.gregochr.home.sonos.testing.Outcomes.noop;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;

import java.util.List;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.command.MuteSpec.Action;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.MuteValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** Mute, unmute and mute toggle: what is read, what is written and to which speaker, and how each fails. */
class ExecutorMuteTest {

    private static MuteSpec spec(Action action) {
        return new MuteSpec(action);
    }

    @Test
    void muteWritesTrueToTheRoomsOwnSpeakerWithoutReadingFirst() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            Outcome.Executed outcome = rig.run(1, spec(Action.MUTE));

            assertThat(applied(outcome)).isEqualTo(new MuteValue(true));
            assertThat(noop(outcome)).isFalse();
            assertThat(rig.sonos.calls()).containsExactly("setMute(1,true)");
            assertThat(rig.sonos.mutedNow(1)).isTrue();
        }
    }

    @Test
    void unmuteWritesFalseWithoutReadingFirstEvenWhenTheSpeakerIsAlreadyUnmuted() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            Outcome.Executed outcome = rig.run(1, spec(Action.UNMUTE));

            assertThat(applied(outcome)).isEqualTo(new MuteValue(false));
            assertThat(rig.sonos.calls()).containsExactly("setMute(1,false)");
        }
    }

    @Test
    void aGroupedMembersMuteGoesToItsOwnSpeakerAndNotToTheCoordinator() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.run(2, spec(Action.MUTE));

            assertThat(rig.sonos.calls()).containsExactly("setMute(2,true)");
            assertThat(rig.sonos.mutedNow(1)).isFalse();
        }
    }

    @Test
    void aToggleOfAnUnmutedSpeakerReadsItThenMutesIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.muteOf(1, false);

            Outcome.Executed outcome = rig.run(1, spec(Action.TOGGLE));

            assertThat(applied(outcome)).isEqualTo(new MuteValue(true));
            assertThat(rig.sonos.calls()).containsExactly("mute(1)", "setMute(1,true)");
        }
    }

    @Test
    void aToggleOfAMutedSpeakerReadsItThenUnmutesIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.muteOf(1, true);

            Outcome.Executed outcome = rig.run(1, spec(Action.TOGGLE));

            assertThat(applied(outcome)).isEqualTo(new MuteValue(false));
            assertThat(rig.sonos.calls()).containsExactly("mute(1)", "setMute(1,false)");
        }
    }

    @Test
    void aToggleJudgesTheSpeakerAndNotTheReportedStateWhichMayBeBehind() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, Bodies.muted(true));
            rig.sonos.muteOf(1, false);

            Outcome.Executed outcome = rig.run(1, spec(Action.TOGGLE));

            assertThat(applied(outcome)).isEqualTo(new MuteValue(true));
        }
    }

    @Test
    void aFailedReadEndsTheToggleAtGetMuteAndWritesNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.GET_MUTE, 1, new CallResult.TimedOut<>(Step.GET_MUTE, true));

            var problem = problem(rig.run(1, spec(Action.TOGGLE)));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(problem.extensions()).containsEntry("failedStep", "get-mute");
            assertThat(rig.sonos.calls()).containsExactly("mute(1)");
        }
    }

    @Test
    void aFailedWriteEndsAtSetMuteForEveryActionAndLeavesTheSpeakerAsItWas() throws Exception {
        for (Action action : Action.values()) {
            boolean startsMuted = action == Action.UNMUTE;
            try (SonosRig rig = SonosRig.of(1)) {
                rig.sonos.muteOf(1, startsMuted);
                rig.sonos.failNext(Step.SET_MUTE, 1, new CallResult.TimedOut<>(Step.SET_MUTE, true));

                var problem = problem(rig.run(1, spec(action)));

                assertThat(problem.type()).as(action.name()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
                assertThat(problem.extensions()).containsEntry("failedStep", "set-mute");
                assertThat(rig.sonos.mutedNow(1)).as(action.name()).isEqualTo(startsMuted);
                assertThat(rig.sonos.calls()).as(action.name()).isEqualTo(switch (action) {
                    case MUTE -> List.of("setMute(1,true)");
                    case UNMUTE -> List.of("setMute(1,false)");
                    case TOGGLE -> List.of("mute(1)", "setMute(1,true)");
                });
            }
        }
    }

    @Test
    void aRoomThatHasLeftTheTopologyEndsUnknownAndCallsNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            for (Action action : Action.values()) {
                var problem = problem(rig.run(1, spec(action)));

                assertThat(problem.type()).as(action.name()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            }
            assertThat(rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void noTopologyAtAllEndsUnknownAndCallsNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.setTopology(null);

            var problem = problem(rig.run(1, spec(Action.MUTE)));

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void aMuteIsNeverHeldUpByAHolderOfTheTopologyWriteLock() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Deadline deadline = Deadline.after(rig.time.ticker(), Duration.ofSeconds(30));

            Outcome outcome = rig.locks.underTopologyWrite(deadline, () -> queued(rig, 2, spec(Action.MUTE)));

            assertThat(applied(outcome)).isEqualTo(new MuteValue(true));
        }
    }

    /** Runs a command on the room's queue worker and waits for it, as a lock body that may not throw Exception. */
    private static Outcome queued(SonosRig rig, int room, MuteSpec spec) throws InterruptedException {
        try {
            return rig.runQueued(room, spec);
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("The queued mute did not finish", e);
        }
    }

    @Test
    void aMuteRunThroughTheQueueEndsSucceededAndReachesTheSpeaker() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            Outcome outcome = rig.runQueued(1, spec(Action.MUTE));

            assertThat(applied(outcome)).isEqualTo(new MuteValue(true));
            assertThat(rig.sonos.mutedNow(1)).isTrue();
        }
    }
}
