package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.command.VolumeStepSpec.Direction;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What each spec tells the platform, and how the platform's planner treats them when they are queued. */
class SonosSpecsTest {

    @ParameterizedTest
    @EnumSource(Action.class)
    void aTransportCommandDependsOnGroupingAndGoesStaleAfterFiveSecondsButAPauseAfterThirty(Action action) {
        TransportSpec spec = new TransportSpec(action);

        assertThat(spec.name()).isEqualTo(action.label());
        assertThat(spec.family()).isEmpty();
        assertThat(spec.dependsOn()).containsExactly(SonosKinds.GROUPING);
        assertThat(spec.staleAfter())
            .contains(action == Action.PAUSE ? SonosSpec.PAUSE_LIMIT : SonosSpec.RELATIVE_LIMIT);
        assertThat(SonosSpec.PAUSE_LIMIT).hasSeconds(30);
        assertThat(spec.readsAtRunTime()).isEqualTo(action == Action.PLAYPAUSE);
        assertThat(spec.covers(new TransportSpec(action))).isFalse();
        assertThat(spec.combineWith(new TransportSpec(action))).isEmpty();
        assertThat(spec.desired("before")).isEqualTo("before");
    }

    @Test
    void aVolumeStepDependsOnVolumeAndGoesStale() {
        VolumeStepSpec spec = new VolumeStepSpec(Direction.UP, 1, 3, 60);

        assertThat(spec.name()).isEqualTo("volume-up");
        assertThat(new VolumeStepSpec(Direction.DOWN, 1, 3, 50).target(80)).isEqualTo(50);
        assertThat(new VolumeStepSpec(Direction.DOWN, 1, 3, 50).target(40)).isEqualTo(37);
        assertThat(new VolumeStepSpec(Direction.DOWN, 1, 3, 60).name()).isEqualTo("volume-down");
        assertThat(spec.dependsOn()).containsExactly(SonosKinds.VOLUME);
        assertThat(spec.staleAfter()).contains(SonosSpec.RELATIVE_LIMIT);
        assertThat(spec.readsAtRunTime()).isFalse();
    }

    @Test
    void sameDirectionStepsMergeAndAreCapped() {
        VolumeStepSpec one = new VolumeStepSpec(Direction.UP, 1, 3, 60);

        Optional<Combination> merged = one.combineWith(new VolumeStepSpec(Direction.UP, 4, 3, 60));
        Optional<Combination> capped = new VolumeStepSpec(Direction.UP, 60, 3, 60)
            .combineWith(new VolumeStepSpec(Direction.UP, 60, 3, 60));

        assertThat(merged).contains(new Combination.Merged(new VolumeStepSpec(Direction.UP, 5, 3, 60)));
        assertThat(capped).contains(new Combination.Merged(new VolumeStepSpec(Direction.UP,
            VolumeStepSpec.MAX_STEPS, 3, 60)));
    }

    @Test
    void upAndDownDoNotCombineAndNeitherDoesAStepWithAnotherCommand() {
        VolumeStepSpec up = new VolumeStepSpec(Direction.UP, 1, 3, 60);

        assertThat(up.combineWith(new VolumeStepSpec(Direction.DOWN, 1, 3, 60))).isEmpty();
        assertThat(up.combineWith(new SetVolumeSpec(10, 60))).isEmpty();
        assertThat(up.combineWith(new TransportSpec(Action.PLAY))).isEmpty();
    }

    @Test
    void aStepsTargetStopsAtTheCapAndNeverLowersOnUp() {
        VolumeStepSpec up = new VolumeStepSpec(Direction.UP, 2, 3, 60);
        VolumeStepSpec down = new VolumeStepSpec(Direction.DOWN, 2, 3, 60);

        assertThat(up.target(20)).isEqualTo(26);
        assertThat(up.target(58)).isEqualTo(60);
        assertThat(up.target(60)).isEqualTo(60);
        assertThat(up.target(75)).isEqualTo(75);
        assertThat(down.target(20)).isEqualTo(14);
        assertThat(down.target(4)).isZero();
    }

    @Test
    void aSetIsAVolumeFamilyCommandThatCoversAnEarlierSetAndDesiresTheClampedValue() {
        SetVolumeSpec spec = new SetVolumeSpec(80, 60);

        assertThat(spec.name()).isEqualTo("set-volume");
        assertThat(spec.family()).contains(SonosKinds.VOLUME);
        assertThat(spec.covers(new SetVolumeSpec(10, 60))).isTrue();
        assertThat(spec.covers(new VolumeStepSpec(Direction.UP, 1, 3, 60))).isFalse();
        assertThat(spec.desired(null)).isEqualTo(new VolumeValue(60));
        assertThat(spec.clamped()).isEqualTo(60);
        assertThat(new SetVolumeSpec(30, 60).clamped()).isEqualTo(30);
        assertThat(spec.staleAfter()).isEmpty();
        assertThat(spec.dependsOn()).isEmpty();
    }

    @Test
    void aGroupVolumeDependsOnGroupingAndHasNoFamily() {
        GroupVolumeSpec spec = new GroupVolumeSpec(40);

        assertThat(spec.name()).isEqualTo("group-volume");
        assertThat(spec.family()).isEmpty();
        assertThat(spec.dependsOn()).isEqualTo(Set.of(SonosKinds.GROUPING));
        assertThat(spec.staleAfter()).isEmpty();
    }

    @Test
    void theSecondOfTwoQueuedSetsSupersedesTheFirstAndTheDesiredVolumeIsTheLaterOne() throws Exception {
        try (SonosRig rig = SonosRig.planning(1)) {
            CommandId first = rig.queues.enqueue(rig.room(1), new SetVolumeSpec(10, 60), SonosRig.CLIENT);
            CommandId second = rig.queues.enqueue(rig.room(1), new SetVolumeSpec(80, 60), SonosRig.CLIENT);

            assertThat(rig.outcomeOf(first)).isEqualTo(new Outcome.Superseded(second));
            assertThat(rig.store.get(rig.room(1)).desired().get("volume")).isEqualTo(new VolumeValue(60));
            assertThat(rig.queues.status(second).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void twoQueuedUpsMergeAndAnUpThenADownStayApart() throws Exception {
        try (SonosRig rig = SonosRig.planning(1)) {
            CommandId first = rig.queues.enqueue(rig.room(1), new VolumeStepSpec(Direction.UP, 1, 3, 60),
                SonosRig.CLIENT);
            CommandId second = rig.queues.enqueue(rig.room(1), new VolumeStepSpec(Direction.UP, 1, 3, 60),
                SonosRig.CLIENT);
            CommandId down = rig.queues.enqueue(rig.room(1), new VolumeStepSpec(Direction.DOWN, 1, 3, 60),
                SonosRig.CLIENT);

            assertThat(rig.outcomeOf(first)).isEqualTo(new Outcome.Merged(second));
            assertThat(rig.queues.status(second).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.queues.status(down).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }
}
