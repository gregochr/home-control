package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.Sweep;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The platform's planner with hue's specs, on queues that have no workers, so every command stays queued and can be
 * seen. The reported state of room 1 is on at 60.
 */
class PlannerTest {

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.planning();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private Object desired() {
        return rig.store.get(Fx.ROOM_1).desired().get("lighting");
    }

    @Test
    void anOffSupersedesAQueuedLight() {
        CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
        CommandId off = rig.enqueue(Fx.ROOM_1, new OffSpec(null));
        assertThat(rig.status(light)).isEqualTo(new Outcome.Superseded(off));
        assertThat(rig.phase(off)).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(desired()).isEqualTo(Lighting.ofOn(false));
    }

    @Test
    void twoLightsMergeIntoTheLaterOneWithBothFields() {
        CommandId first = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 50.0, null, null));
        CommandId second = rig.enqueue(Fx.ROOM_1, new LightSpec(null, null, 300, null));
        assertThat(rig.status(first)).isEqualTo(new Outcome.Merged(second));
        assertThat(rig.phase(second)).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(desired()).isEqualTo(new Lighting(true, 50.0, 300, null));
    }

    @Test
    void aLaterBrightnessWinsOverAnEarlierOneInTheMerge() {
        rig.enqueue(Fx.ROOM_1, new LightSpec(null, 50.0, 300, null));
        rig.enqueue(Fx.ROOM_1, new LightSpec(null, 20.0, null, null));
        assertThat(desired()).isEqualTo(new Lighting(true, 20.0, 300, null));
    }

    @Test
    void anOnAfterALightMergesIntoALightThatIsOn() {
        CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
        CommandId on = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        assertThat(rig.status(light)).isEqualTo(new Outcome.Merged(on));
        assertThat(desired()).isEqualTo(new Lighting(true, 30.0, null, null));
    }

    @Test
    void twoTogglesInARowCancelOutAndAreBothNoops() {
        CommandId first = rig.enqueue(Fx.ROOM_1, new ToggleSpec(null));
        CommandId second = rig.enqueue(Fx.ROOM_1, new ToggleSpec(null));
        assertThat(rig.status(first)).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(rig.status(second)).isEqualTo(new Outcome.Succeeded(true, null));
    }

    @Test
    void aToggleThenAnOnKeepsBothAndAimsAtOn() {
        CommandId toggle = rig.enqueue(Fx.ROOM_1, new ToggleSpec(null));
        rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        assertThat(rig.phase(toggle)).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(desired()).isEqualTo(Lighting.ofOn(true));
    }

    @Test
    void aToggleReadsTheReportedStateWhenQueuedAlone() {
        rig.enqueue(Fx.ROOM_1, new ToggleSpec(null));
        assertThat(desired()).isEqualTo(Lighting.ofOn(false));
    }

    @Test
    void aRecallSupersedesAQueuedOnAndLight() {
        CommandId on = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        CommandId recall = rig.enqueue(Fx.ROOM_1, new RecallSpec(org.gregochr.home.platform.core.ResourceKey.of(
            "room_1_scene_1"), RecallMode.ACTIVE, null, null));
        assertThat(rig.status(on)).isEqualTo(new Outcome.Superseded(recall));
        assertThat(desired()).isEqualTo(new Lighting(true, null, null, "room_1_scene_1"));
    }

    @Test
    void anOnAfterARecallLeavesTheRecallQueued() {
        CommandId recall = rig.enqueue(Fx.ROOM_1, new RecallSpec(org.gregochr.home.platform.core.ResourceKey.of(
            "room_1_scene_1"), RecallMode.ACTIVE, null, null));
        CommandId on = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        assertThat(rig.phase(recall)).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(rig.phase(on)).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void aGroupsQueueAndTheHomesAreSeparate() {
        CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
        CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
        assertThat(rig.phase(light)).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(rig.phase(allOff)).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    // ---- the all-off sweep ----

    @Test
    void theSweepSupersedesALightQueuedBeforeTheAllOff() {
        CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
        CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
        Sweep sweep = rig.queues.supersedeQueued(Fx.ROOM_1, HueFamilyProjection.LIGHTING, allOff);
        assertThat(sweep.superseded()).isEqualTo(1);
        assertThat(sweep.runningBefore()).isEqualTo(Optional.empty());
        assertThat(rig.status(light)).isEqualTo(new Outcome.Superseded(allOff));
    }

    @Test
    void aLightAcceptedAfterTheAllOffSurvivesTheSweep() {
        CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
        CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
        Sweep sweep = rig.queues.supersedeQueued(Fx.ROOM_1, HueFamilyProjection.LIGHTING, allOff);
        assertThat(sweep.superseded()).isZero();
        assertThat(rig.phase(light)).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void aLightMergedAcrossTheAllOffKeepsTheLaterSequenceAndSurvivesTheSweep() {
        CommandId earlier = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
        CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
        CommandId later = rig.enqueue(Fx.ROOM_1, new LightSpec(null, null, 400, null));
        assertThat(rig.status(earlier)).isEqualTo(new Outcome.Merged(later));

        Sweep sweep = rig.queues.supersedeQueued(Fx.ROOM_1, HueFamilyProjection.LIGHTING, allOff);

        assertThat(sweep.superseded()).as("the merged light was accepted after the all-off").isZero();
        assertThat(rig.phase(later)).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(desired()).isEqualTo(new Lighting(true, 30.0, 400, null));
    }

    @Test
    void anOffQueuedBeforeTheAllOffIsSweptToo() {
        CommandId off = rig.enqueue(Fx.ZONE_A, new OffSpec(null));
        CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
        assertThat(rig.queues.supersedeQueued(Fx.ZONE_A, HueFamilyProjection.LIGHTING, allOff).superseded())
            .isEqualTo(1);
        assertThat(rig.status(off)).isEqualTo(new Outcome.Superseded(allOff));
    }
}
