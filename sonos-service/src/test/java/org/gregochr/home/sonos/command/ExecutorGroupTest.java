package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.applied;
import static org.gregochr.home.sonos.testing.Outcomes.noop;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.GroupingValue;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** Group, ungroup and group/toggle: what they call, what they wait for, and what they leave in state. */
class ExecutorGroupTest {

    private static RoomState reported(SonosRig rig, int number) {
        return (RoomState) rig.store.get(rig.room(number)).reported();
    }

    private static SonosRig oneAndAPair() throws Exception {
        SonosRig rig = SonosRig.of(1, 2, 3);
        rig.sonos.publish(Topologies.groups(2, new int[] {1}, new int[] {2, 3}));
        return rig;
    }

    @Test
    void aJoinGoesToTheCoordinatorOfTheTargetsGroupAndIsVerifiedByARead() throws Exception {
        try (SonosRig rig = oneAndAPair()) {
            Outcome outcome = rig.run(1, new GroupSpec("room_1", "room_3"));

            assertThat(rig.sonos.calls()).containsExactly("readTopology(1)", "join(1,2)", "readTopology(1)");
            assertThat(applied(outcome)).isEqualTo(new GroupingValue("room_2", List.of("room_1", "room_2", "room_3")));
            assertThat(noop(outcome)).isFalse();
        }
    }

    @Test
    void everyRoomsGroupingIsInStateBeforeTheOutcomeIsKnown() throws Exception {
        try (SonosRig rig = oneAndAPair()) {
            rig.run(1, new GroupSpec("room_1", "room_2"));

            assertThat(reported(rig, 1).coordinator()).isEqualTo("room_2");
            assertThat(reported(rig, 3).members()).containsExactly("room_1", "room_2", "room_3");
        }
    }

    @Test
    void aRoomAlreadyInTheTargetsGroupIsANoopThatMakesNoCall() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Outcome outcome = rig.run(2, new GroupSpec("room_2", "room_1"));

            assertThat(noop(outcome)).isTrue();
            assertThat(rig.sonos.calls()).containsExactly("readTopology(2)");
        }
    }

    @Test
    void aTargetThatHasLeftTheHouseholdIsNamedAndNothingIsSent() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 1));

            Problem problem = problem(rig.run(1, new GroupSpec("room_1", "room_2")));

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(problem.extensions()).containsEntry("failedStep", "to");
            assertThat(rig.sonos.calls()).containsExactly("readTopology(1)");
        }
    }

    @Test
    void aRoomThatHasLeftTheTopologyIsGone() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            Problem problem = problem(rig.run(1, new GroupSpec("room_1", "room_2")));

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(problem.extensions()).doesNotContainKey("failedStep");
        }
    }

    @Test
    void aSlowSpeakerIsPolledAgainAfterAQuarterOfASecond() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            Topology apart = Topologies.of(5, 1, 2);
            rig.sonos.regroupsApply(false);
            rig.sonos.readsAnswer(new CallResult.Ok<>(apart));
            rig.sonos.readsAnswer(new CallResult.Ok<>(apart));
            rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.grouped(6, 1, 2)));
            var start = rig.clock.instant();

            Outcome outcome = rig.run(2, new GroupSpec("room_2", "room_1"));

            assertThat(applied(outcome)).isEqualTo(new GroupingValue("room_1", List.of("room_1", "room_2")));
            assertThat(rig.sonos.calls()).containsExactly("readTopology(2)", "join(2,1)", "readTopology(2)",
                "readTopology(2)");
            assertThat(Duration.between(start, rig.clock.instant())).isEqualTo(Duration.ofMillis(250));
        }
    }

    @Test
    void aRegroupThatNeverSettlesPollsForTwoSecondsThenIsAMismatch() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.regroupsApply(false);
            var start = rig.clock.instant();

            Problem problem = problem(rig.run(2, new GroupSpec("room_2", "room_1")));

            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "regroup-mismatch")
                .containsEntry("failedStep", "regroup");
            assertThat(rig.sonos.calls().stream().filter("readTopology(2)"::equals)).hasSize(6);
            assertThat(Duration.between(start, rig.clock.instant())).isEqualTo(Duration.ofSeconds(2));
        }
    }

    @Test
    void theCommandDeadlineCutsTheVerifyShort() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.regroupsApply(false);
            var deadline = Duration.ofMillis(600);
            var start = rig.clock.instant();

            Problem problem = problem(rig.runUntil(2, new GroupSpec("room_2", "room_1"), deadline));

            assertThat(problem.extensions()).containsEntry("reason", "regroup-mismatch");
            assertThat(rig.sonos.calls().stream().filter("readTopology(2)"::equals)).hasSize(4);
            assertThat(rig.clock.instant()).isBefore(start.plus(deadline));
        }
    }

    @Test
    void aFailedVerifyingReadIsTheOutcome() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            Topology apart = Topologies.of(5, 1, 2);
            rig.sonos.regroupsApply(false);
            rig.sonos.readsAnswer(new CallResult.Ok<>(apart));
            rig.sonos.readsAnswer(new CallResult.TimedOut<>(Step.READ_TOPOLOGY, true));

            Problem problem = problem(rig.run(2, new GroupSpec("room_2", "room_1")));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(problem.extensions()).containsEntry("failedStep", "read-topology");
        }
    }

    @Test
    void aFailedFirstReadIsTheOutcomeAndNothingIsSent() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.failNext(Step.READ_TOPOLOGY, 1, new CallResult.Unreachable<>(
                Reason.NO_ROUTE, Step.READ_TOPOLOGY));

            Problem problem = problem(rig.run(1, new GroupSpec("room_1", "room_2")));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rig.sonos.calls()).containsExactly("readTopology(1)");
        }
    }

    @Test
    void aFailedJoinNamesItsStepAndPublishesNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.failNext(Step.JOIN, 1, new CallResult.TimedOut<>(Step.JOIN, true));

            Problem problem = problem(rig.run(1, new GroupSpec("room_1", "room_2")));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(problem.extensions()).containsEntry("failedStep", "join");
            assertThat(rig.sonos.calls()).containsExactly("readTopology(1)", "join(1,2)");
        }
    }

    @Test
    void aMemberThatLeavesIsAloneAndTheRestStayTogether() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3)) {
            Outcome outcome = rig.run(2, new UngroupSpec("room_2"));

            assertThat(rig.sonos.calls()).containsExactly("readTopology(2)", "leave(2)", "readTopology(2)");
            assertThat(applied(outcome)).isEqualTo(new GroupingValue("room_2", List.of("room_2")));
            assertThat(reported(rig, 1).members()).containsExactly("room_1", "room_3");
            assertThat(reported(rig, 1).coordinator()).isEqualTo("room_1");
        }
    }

    @Test
    void aCoordinatorThatLeavesHandsTheGroupToAnotherRoom() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.run(1, new UngroupSpec("room_1"));

            assertThat(rig.sonos.calls()).contains("leave(1)");
            assertThat(reported(rig, 2).coordinator()).isEqualTo("room_2");
            assertThat(reported(rig, 1).members()).containsExactly("room_1");
        }
    }

    @Test
    void aRoomAloneIsAlreadyUngrouped() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            Outcome outcome = rig.run(1, new UngroupSpec("room_1"));

            assertThat(noop(outcome)).isTrue();
            assertThat(rig.sonos.calls()).containsExactly("readTopology(1)");
        }
    }

    @Test
    void aFailedLeaveNamesItsStep() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.failNext(Step.LEAVE, 2, new CallResult.ApiDisabled<>(Step.LEAVE));

            Problem problem = problem(rig.run(2, new UngroupSpec("room_2")));

            assertThat(problem.type()).isEqualTo(ProblemType.API_DISABLED);
            assertThat(problem.extensions()).containsEntry("failedStep", "leave");
        }
    }

    @Test
    void aToggleJoinsTheDefaultCoordinatorWhenTheRoomIsNotInItsGroup() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            Outcome outcome = rig.run(2, new GroupToggleSpec("room_2", "room_1"));

            assertThat(rig.sonos.calls()).contains("join(2,1)");
            assertThat(applied(outcome)).isEqualTo(new GroupingValue("room_1", List.of("room_1", "room_2")));
        }
    }

    @Test
    void aToggleLeavesWhenTheRoomIsInTheDefaultCoordinatorsGroup() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Outcome outcome = rig.run(2, new GroupToggleSpec("room_2", "room_1"));

            assertThat(rig.sonos.calls()).contains("leave(2)").doesNotContain("join(2,1)");
            assertThat(applied(outcome)).isEqualTo(new GroupingValue("room_2", List.of("room_2")));
        }
    }

    @Test
    void aToggleDecidesFromItsOwnFreshReadNotFromWhatStateSaid() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.grouped(7, 1, 2));

            rig.run(2, new GroupToggleSpec("room_2", "room_1"));

            assertThat(rig.sonos.calls()).contains("leave(2)").doesNotContain("join(2,1)");
        }
    }

    @Test
    void aToggleWhoseDefaultCoordinatorHasLeftTheHouseholdNamesIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            Problem problem = problem(rig.run(2, new GroupToggleSpec("room_2", "room_1")));

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(problem.extensions()).containsEntry("failedStep", "to");
        }
    }
}
