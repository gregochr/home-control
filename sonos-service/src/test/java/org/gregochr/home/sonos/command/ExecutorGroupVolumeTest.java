package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.util.Map;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** Group volume: every member to one volume, each under its own cap. */
class ExecutorGroupVolumeTest {

    @Test
    void everyMemberIsSetInKeyOrderUnderItsOwnCap() throws Exception {
        try (SonosRig rig = SonosRig.grouped(TestSettings.volumes(3, 60, Map.of("room_2", 30)), 2, 1, 3)) {
            Outcome outcome = rig.groupVolume(1, 50);

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsSubsequence("setVolume(1,50)", "setVolume(2,30)", "setVolume(3,50)");
        }
    }

    @Test
    void aValueAboveTheGlobalCapIsCappedPerRoom() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.groupVolume(1, 100);

            assertThat(rig.sonos.calls()).contains("setVolume(1,60)", "setVolume(2,60)");
        }
    }

    @Test
    void aFixedVolumeMemberIsSkipped() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.report(2, Bodies.fixed(true));

            Outcome outcome = rig.groupVolume(1, 40);

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).contains("setVolume(1,40)").doesNotContain("setVolume(2,40)");
        }
    }

    @Test
    void aGroupOfFixedMembersIsAConflict() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.report(1, Bodies.fixed(true));
            rig.sonos.report(2, Bodies.fixed(true));

            var problem = problem(rig.groupVolume(1, 40));

            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "fixed-volume");
        }
    }

    @Test
    void aFailureDoesNotStopTheRestAndTheFirstFailureIsTheOutcome() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3)) {
            rig.sonos.failNext(Step.SET_VOLUME, 1, new CallResult.TimedOut<>(Step.SET_VOLUME, true));
            rig.sonos.failNext(Step.SET_VOLUME, 2, new CallResult.ApiDisabled<>(Step.SET_VOLUME));

            var problem = problem(rig.groupVolume(1, 40));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(problem.extensions()).containsEntry("failedStep", "volume/room_1");
            assertThat(rig.sonos.calls()).contains("setVolume(3,40)");
        }
    }

    @Test
    void afterwardsEveryMembersSettlingIsClearedAndItsStateReadAgain() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.groupVolume(2, 40);

            assertThat(rig.sonos.calls()).contains("refresh(1,RENDERING_CONTROL)", "refresh(2,RENDERING_CONTROL)");
        }
    }

    @Test
    void aRoomThatHasLeftTheTopologyIsGone() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            assertThat(problem(rig.groupVolume(1, 40)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }

    @Test
    void itSupersedesASetVolumeStillQueuedOnAMember() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            FakeSonos.Gate gate = rig.sonos.hold(Step.PLAY, 1);
            rig.commands.transport("room_2", Action.PLAY, SonosRig.CLIENT);
            gate.awaitEntered();
            CommandId queued = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);

            rig.groupVolume(1, 40);
            gate.release();

            assertThat(rig.queues.outcomes().find(queued).orElseThrow().outcome())
                .isInstanceOf(Outcome.Superseded.class);
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,10)");
        }
    }
}
