package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.room.MuteValue;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** What a mute spec tells the platform, and how the platform's planner treats mute commands queued together. */
class MuteSpecTest {

    @ParameterizedTest
    @EnumSource(MuteSpec.Action.class)
    void everyMuteCommandIsInTheMuteFamilyAndNeverSupersededByAnUnrelatedSpec(MuteSpec.Action action) {
        MuteSpec spec = new MuteSpec(action);

        assertThat(spec.family()).contains(SonosKinds.MUTE);
        assertThat(spec.name()).isEqualTo(action.label());
        assertThat(spec.covers(new SetVolumeSpec(10, 60))).isFalse();
        assertThat(spec.covers(new TransportSpec(TransportSpec.Action.PLAY))).isFalse();
        assertThat(spec.combineWith(new SetVolumeSpec(10, 60))).isEmpty();
    }

    @Test
    void theNamesAreMuteUnmuteAndMuteToggle() {
        assertThat(new MuteSpec(MuteSpec.Action.MUTE).name()).isEqualTo("mute");
        assertThat(new MuteSpec(MuteSpec.Action.UNMUTE).name()).isEqualTo("unmute");
        assertThat(new MuteSpec(MuteSpec.Action.TOGGLE).name()).isEqualTo("mute-toggle");
    }

    @Test
    void muteAndUnmuteAreAbsoluteSoTheyNeverGoStaleDependOnNothingAndReadNothing() {
        for (MuteSpec.Action action : List.of(MuteSpec.Action.MUTE, MuteSpec.Action.UNMUTE)) {
            MuteSpec spec = new MuteSpec(action);

            assertThat(spec.staleAfter()).isEmpty();
            assertThat(spec.dependsOn()).isEmpty();
            assertThat(spec.readsAtRunTime()).isFalse();
        }
    }

    @Test
    void aToggleIsRelativeSoItGoesStaleDependsOnItsOwnFamilyAndReadsTheDeviceWhenItRuns() {
        MuteSpec toggle = new MuteSpec(MuteSpec.Action.TOGGLE);

        assertThat(toggle.staleAfter()).contains(SonosSpec.RELATIVE_LIMIT);
        assertThat(toggle.dependsOn()).isEqualTo(Set.of(SonosKinds.MUTE));
        assertThat(toggle.readsAtRunTime()).isTrue();
    }

    @Test
    void muteAndUnmuteCoverAnyEarlierMuteCommandAndAToggleCoversNothing() {
        for (MuteSpec.Action covering : List.of(MuteSpec.Action.MUTE, MuteSpec.Action.UNMUTE)) {
            for (MuteSpec.Action earlier : MuteSpec.Action.values()) {
                assertThat(new MuteSpec(covering).covers(new MuteSpec(earlier))).as(covering + " covers " + earlier)
                    .isTrue();
            }
        }
        for (MuteSpec.Action earlier : MuteSpec.Action.values()) {
            assertThat(new MuteSpec(MuteSpec.Action.TOGGLE).covers(new MuteSpec(earlier))).isFalse();
        }
    }

    @Test
    void noPairOfMuteCommandsEverCombines() {
        for (MuteSpec.Action now : MuteSpec.Action.values()) {
            for (MuteSpec.Action earlier : MuteSpec.Action.values()) {
                assertThat(new MuteSpec(now).combineWith(new MuteSpec(earlier))).as(now + " after " + earlier)
                    .isEmpty();
            }
        }
    }

    @Test
    void theDesiredValueOfMuteAndUnmuteIsAbsoluteWhateverCameBefore() {
        for (Object before : new Object[] {null, new MuteValue(true), new MuteValue(false), "x"}) {
            assertThat(new MuteSpec(MuteSpec.Action.MUTE).desired(before)).isEqualTo(new MuteValue(true));
            assertThat(new MuteSpec(MuteSpec.Action.UNMUTE).desired(before)).isEqualTo(new MuteValue(false));
        }
    }

    @Test
    void theDesiredValueOfAToggleIsTheOppositeOfAKnownMuteAndUnknownOtherwise() {
        MuteSpec toggle = new MuteSpec(MuteSpec.Action.TOGGLE);

        assertThat(toggle.desired(new MuteValue(true))).isEqualTo(new MuteValue(false));
        assertThat(toggle.desired(new MuteValue(false))).isEqualTo(new MuteValue(true));
        assertThat(toggle.desired(null)).isNull();
        assertThat(toggle.desired("x")).isNull();
    }

    @Test
    void aLaterMuteCoversAQueuedToggleAndAQueuedUnmuteAndTheDesiredValueIsTheLaterOne() throws Exception {
        try (SonosRig rig = SonosRig.planning(1)) {
            CommandId toggle = rig.queues.enqueue(rig.room(1), new MuteSpec(MuteSpec.Action.TOGGLE), SonosRig.CLIENT);
            CommandId unmute = rig.queues.enqueue(rig.room(1), new MuteSpec(MuteSpec.Action.UNMUTE), SonosRig.CLIENT);
            CommandId mute = rig.queues.enqueue(rig.room(1), new MuteSpec(MuteSpec.Action.MUTE), SonosRig.CLIENT);

            assertThat(rig.outcomeOf(toggle)).isEqualTo(new Outcome.Superseded(mute));
            assertThat(rig.outcomeOf(unmute)).isEqualTo(new Outcome.Superseded(mute));
            assertThat(rig.queues.status(mute).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.store.get(rig.room(1)).desired().get("mute")).isEqualTo(new MuteValue(true));
        }
    }

    @Test
    void aToggleNeverSupersedesAnEarlierMuteAndTwoTogglesStayQueuedAsTwo() throws Exception {
        try (SonosRig rig = SonosRig.planning(1)) {
            CommandId mute = rig.queues.enqueue(rig.room(1), new MuteSpec(MuteSpec.Action.MUTE), SonosRig.CLIENT);
            CommandId first = rig.queues.enqueue(rig.room(1), new MuteSpec(MuteSpec.Action.TOGGLE), SonosRig.CLIENT);
            CommandId second = rig.queues.enqueue(rig.room(1), new MuteSpec(MuteSpec.Action.TOGGLE),
                SonosRig.CLIENT);

            for (CommandId id : List.of(mute, first, second)) {
                assertThat(rig.queues.status(id).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            }
            assertThat(rig.store.get(rig.room(1)).desired().get("mute")).isEqualTo(new MuteValue(true));
        }
    }

    @Test
    void theMuteOfOneRoomIsNotCoveredByTheMuteOfAnother() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            CommandId one = rig.queues.enqueue(rig.room(1), new MuteSpec(MuteSpec.Action.MUTE), SonosRig.CLIENT);
            rig.queues.enqueue(rig.room(2), new MuteSpec(MuteSpec.Action.UNMUTE), SonosRig.CLIENT);

            assertThat(rig.queues.status(one).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.store.get(rig.room(1)).desired().get("mute")).isEqualTo(new MuteValue(true));
        }
    }
}
