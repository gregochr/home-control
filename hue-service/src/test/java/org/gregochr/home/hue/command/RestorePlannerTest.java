package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/**
 * How a snapshot and a restore queue: the snapshot depends on {@code lighting} and is never superseded, a restore
 * covers nothing, and an off, an all-off and a scene recall queued after a restore cover it. The queues in the first
 * tests have no workers, so every command stays queued and can be seen.
 */
class RestorePlannerTest {

    private static final RecallSpec RECALL = new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null,
        null);

    @Test
    void anOnThenASnapshotThenARecallLeavesTheOnToRunBeforeTheSnapshot() throws Exception {
        try (HueRig rig = HueRig.planning()) {
            CommandId on = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
            CommandId snapshot = rig.enqueue(Fx.ROOM_1, new SnapshotSpec());
            CommandId recall = rig.enqueue(Fx.ROOM_1, RECALL);

            assertThat(rig.phase(on)).as("the recall cannot supersede the on across the snapshot")
                .isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.phase(snapshot)).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.phase(recall)).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void theSnapshotRunsAfterTheOnAndBeforeTheRecallSoItSeesTheRoomOn() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (HueRig rig = HueRig.running(TestPatience.SOCKET)) {
            rig.kit.fake().enqueueAt(HueRig.groupedPath(20), FakeBridge.holdUntil(release, FakeBridge.json(200,
                HueRig.OK)));
            rig.kit.fake().enqueueAt(HueRig.LIGHTS, FakeBridge.json(200, RestoreTestBase.lightsRead(
                RestoreTestBase.AS_IS)));
            rig.kit.fake().enqueueAt(HueRig.scenePath(301), FakeBridge.json(200, HueRig.OK));
            CommandId on = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
            rig.awaitRequestFor(on, HueRig.groupedPath(20));
            CommandId snapshot = rig.enqueue(Fx.ROOM_1, new SnapshotSpec());
            CommandId recall = rig.enqueue(Fx.ROOM_1, RECALL);
            release.countDown();

            assertThat(rig.outcome(on)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.outcome(snapshot)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.outcome(recall)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.kit.fake().requests()).extracting(FakeBridge.Recorded::path).containsExactly(
                HueRig.groupedPath(20), HueRig.LIGHTS, HueRig.scenePath(301));
        } finally {
            release.countDown();
        }
    }

    @Test
    void aRestoreQueuedBehindOtherCommandsSupersedesNoneOfThem() throws Exception {
        try (HueRig rig = HueRig.planning()) {
            CommandId toggle = rig.enqueue(Fx.ROOM_1, new ToggleSpec(null));
            CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
            CommandId recall = rig.enqueue(Fx.ROOM_1, RECALL);
            CommandId restore = rig.enqueue(Fx.ROOM_1, new RestoreSpec(5_000));

            assertThat(rig.phase(toggle)).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.status(light)).isEqualTo(new Outcome.Superseded(recall));
            assertThat(rig.phase(recall)).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.phase(restore)).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void aRestoreAfterALightSupersedesItNotAndTwoRestoresNeverCombine() throws Exception {
        try (HueRig rig = HueRig.planning()) {
            CommandId light = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));
            CommandId restore = rig.enqueue(Fx.ROOM_1, new RestoreSpec(5_000));
            CommandId second = rig.enqueue(Fx.ROOM_1, new RestoreSpec(7_000));

            assertThat(rig.phase(light)).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.phase(restore)).as("two restores are two fades").isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.phase(second)).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void anOffQueuedAfterARestoreCoversIt() throws Exception {
        try (HueRig rig = HueRig.planning()) {
            CommandId restore = rig.enqueue(Fx.ROOM_1, new RestoreSpec(5_000));
            CommandId off = rig.enqueue(Fx.ROOM_1, new OffSpec(null));
            assertThat(rig.status(restore)).isEqualTo(new Outcome.Superseded(off));
        }
    }

    @Test
    void aSceneRecallQueuedAfterARestoreCoversIt() throws Exception {
        try (HueRig rig = HueRig.planning()) {
            CommandId restore = rig.enqueue(Fx.ROOM_1, new RestoreSpec(5_000));
            CommandId recall = rig.enqueue(Fx.ROOM_1, RECALL);
            assertThat(rig.status(restore)).isEqualTo(new Outcome.Superseded(recall));
        }
    }

    @Test
    void anAllOffQueuedAfterARestoreCoversItBecauseItSweepsEveryGroupsLightingCommands() throws Exception {
        try (HueRig rig = HueRig.planning()) {
            CommandId restore = rig.enqueue(Fx.ROOM_1, new RestoreSpec(5_000));
            CommandId snapshot = rig.enqueue(Fx.ZONE_A, new SnapshotSpec());
            CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));

            rig.queues.supersedeQueued(Fx.ROOM_1, HueFamilyProjection.LIGHTING, allOff);
            rig.queues.supersedeQueued(Fx.ZONE_A, HueFamilyProjection.LIGHTING, allOff);

            assertThat(rig.status(restore)).isEqualTo(new Outcome.Superseded(allOff));
            assertThat(rig.phase(snapshot)).as("a snapshot has no family, so nothing supersedes it")
                .isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void aSnapshotIsNeverSupersededNotEvenByAnOff() throws Exception {
        try (HueRig rig = HueRig.planning()) {
            CommandId snapshot = rig.enqueue(Fx.ROOM_1, new SnapshotSpec());
            CommandId off = rig.enqueue(Fx.ROOM_1, new OffSpec(null));
            assertThat(rig.phase(snapshot)).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.phase(off)).isEqualTo(CommandStatus.Phase.QUEUED);
        }
    }

    @Test
    void aRestoreShowsTheValueBeforeItAsItsDesiredLightingAndASnapshotShowsNone() throws Exception {
        try (HueRig rig = HueRig.planning()) {
            rig.enqueue(Fx.ROOM_1, new SnapshotSpec());
            assertThat(rig.store.get(Fx.ROOM_1).desired()).isNull();

            rig.enqueue(Fx.ROOM_1, new RestoreSpec(5_000));

            assertThat(rig.store.get(Fx.ROOM_1).desired())
                .containsEntry("lighting", new Lighting(true, 60.0, null, null));
        }
    }
}
