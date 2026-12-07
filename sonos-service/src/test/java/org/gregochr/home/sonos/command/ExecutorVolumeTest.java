package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.testing.Outcomes.applied;
import static org.gregochr.home.sonos.testing.Outcomes.noop;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.util.Map;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.VolumeStepSpec.Direction;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** Volume set, up and down: what is read, what is written, and the caps. */
class ExecutorVolumeTest {

    @Test
    void setWritesTheVolumeToTheRoomsOwnSpeaker() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Outcome outcome = rig.run(2, new SetVolumeSpec(30, 60));

            assertThat(applied(outcome)).isEqualTo(new VolumeValue(30));
            assertThat(rig.sonos.calls()).containsExactly("setVolume(2,30)");
        }
    }

    @Test
    void setIsClampedToTheCapAndSaysSo() throws Exception {
        try (SonosRig rig = SonosRig.of(1); LogCapture log = new LogCapture()) {
            Outcome outcome = rig.run(1, new SetVolumeSpec(80, 60));

            assertThat(applied(outcome)).isEqualTo(new VolumeValue(60));
            assertThat(rig.sonos.calls()).containsExactly("setVolume(1,60)");
            assertThat(log.messages()).contains("Volume clamped room=room_1 requested=80 cap=60");
        }
    }

    @Test
    void anUnexpectedFailureWhileSettingPropagatesAndLeavesTheLocksFree() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.onCall(call -> {
                throw new IllegalStateException("the fake broke");
            });

            assertThatThrownBy(() -> rig.run(1, new SetVolumeSpec(30, 60)))
                .isInstanceOf(IllegalStateException.class).hasMessage("the fake broke");

            rig.sonos.onCall(call -> { });
            assertThat(applied(rig.run(1, new SetVolumeSpec(31, 60)))).isEqualTo(new VolumeValue(31));
        }
    }

    @Test
    void anUnexpectedFailureWhileSteppingPropagatesAndLeavesTheLocksFree() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 20);
            rig.sonos.onCall(call -> {
                throw new IllegalStateException("the fake broke");
            });

            assertThatThrownBy(() -> rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60)))
                .isInstanceOf(IllegalStateException.class).hasMessage("the fake broke");

            rig.sonos.onCall(call -> { });
            assertThat(applied(rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60)))).isEqualTo(new VolumeValue(23));
        }
    }

    @Test
    void setBelowTheCapDoesNotLogAClamp() throws Exception {
        try (SonosRig rig = SonosRig.of(1); LogCapture log = new LogCapture()) {
            rig.run(1, new SetVolumeSpec(60, 60));

            assertThat(log.messages()).noneMatch(message -> message.startsWith("Volume clamped"));
        }
    }

    @Test
    void setOnAFixedVolumeRoomIsAConflictAndCallsNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, Bodies.fixed(true));

            var problem = problem(rig.run(1, new SetVolumeSpec(30, 60)));

            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "fixed-volume");
            assertThat(rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void aFailedSetNamesItsStep() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.SET_VOLUME, 1, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

            var problem = problem(rig.run(1, new SetVolumeSpec(30, 60)));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(problem.extensions()).containsEntry("failedStep", "set-volume");
        }
    }

    @Test
    void setOnARoomThatHasLeftTheTopologyIsGone() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            var problem = problem(rig.run(1, new SetVolumeSpec(30, 60)));

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }

    @Test
    void upReadsTheVolumeThenRaisesItByOneStep() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 20);

            Outcome outcome = rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60));

            assertThat(applied(outcome)).isEqualTo(new VolumeValue(23));
            assertThat(rig.sonos.calls()).containsExactly("volume(1)", "setVolume(1,23)");
        }
    }

    @Test
    void mergedStepsMoveByAllOfThem() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 20);

            Outcome outcome = rig.run(1, new VolumeStepSpec(Direction.UP, 3, 3, 60));

            assertThat(applied(outcome)).isEqualTo(new VolumeValue(29));
        }
    }

    @Test
    void upStopsAtTheCap() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 58);

            Outcome outcome = rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60));

            assertThat(applied(outcome)).isEqualTo(new VolumeValue(60));
        }
    }

    @Test
    void upAtTheCapIsANoopThatWritesNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 60);

            Outcome outcome = rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60));

            assertThat(noop(outcome)).isTrue();
            assertThat(rig.sonos.calls()).containsExactly("volume(1)");
        }
    }

    @Test
    void upAboveTheCapNeverLowersTheVolume() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 75);

            Outcome outcome = rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60));

            assertThat(noop(outcome)).isTrue();
            assertThat(rig.sonos.volumeNow(1)).isEqualTo(75);
        }
    }

    @Test
    void downLowersByOneStepAndStopsAtZero() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 20);
            Outcome first = rig.run(1, new VolumeStepSpec(Direction.DOWN, 1, 3, 60));
            assertThat(applied(first)).isEqualTo(new VolumeValue(17));

            rig.sonos.volumeOf(1, 2);
            Outcome second = rig.run(1, new VolumeStepSpec(Direction.DOWN, 1, 3, 60));
            assertThat(applied(second)).isEqualTo(new VolumeValue(0));
        }
    }

    @Test
    void upAndDownOnAFixedVolumeRoomAreAConflictAndCallNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, Bodies.fixed(true));

            for (Direction direction : Direction.values()) {
                var problem = problem(rig.run(1, new VolumeStepSpec(direction, 1, 3, 60)));
                assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
                assertThat(problem.extensions()).containsEntry("reason", "fixed-volume");
            }
            assertThat(rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void downFromAboveTheCapLandsOnTheCap() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 80);

            Outcome outcome = rig.run(1, new VolumeStepSpec(Direction.DOWN, 1, 3, 50));

            assertThat(applied(outcome)).isEqualTo(new VolumeValue(50));
            assertThat(rig.sonos.calls()).containsExactly("volume(1)", "setVolume(1,50)");
        }
    }

    @Test
    void downAtZeroIsANoop() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.volumeOf(1, 0);

            assertThat(noop(rig.run(1, new VolumeStepSpec(Direction.DOWN, 1, 3, 60)))).isTrue();
        }
    }

    @Test
    void aFailedReadNamesItsStepAndWritesNothing() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.GET_VOLUME, 1, new CallResult.TimedOut<>(Step.GET_VOLUME, true));

            var problem = problem(rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60)));

            assertThat(problem.extensions()).containsEntry("failedStep", "get-volume");
            assertThat(rig.sonos.calls()).containsExactly("volume(1)");
        }
    }

    @Test
    void aFailedWriteAfterAReadNamesTheWrite() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.SET_VOLUME, 1, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

            var problem = problem(rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60)));

            assertThat(problem.extensions()).containsEntry("failedStep", "set-volume");
        }
    }

    @Test
    void stepOnARoomThatHasLeftTheTopologyIsGone() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            assertThat(problem(rig.run(1, new VolumeStepSpec(Direction.UP, 1, 3, 60))).type())
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }

    @Test
    void aRoomsOwnCapAppliesToItsCommands() throws Exception {
        try (SonosRig rig = SonosRig.of(TestSettings.volumes(3, 60, Map.of("room_1", 25)), 1)) {
            assertThat(rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow()
                .volumeCap()).isEqualTo(25);
        }
    }
}
