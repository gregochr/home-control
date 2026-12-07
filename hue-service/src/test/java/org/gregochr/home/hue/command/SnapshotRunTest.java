package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

/** A snapshot against the fake bridge: the one read it makes, what it keeps, and what the group's state shows. */
class SnapshotRunTest extends RestoreTestBase {

    private Instant snapshotAt(ResourceId group) {
        return ((GroupState) rig.store.get(group).reported()).snapshotAt();
    }

    @Test
    void aSnapshotIsOneGetOfEveryLightAndWritesNothing() throws Exception {
        snapshotOf(Fx.ROOM_1, AS_IS);
        assertThat(rig.kit.fake().requests()).hasSize(1);
        FakeBridge.Recorded read = onlyRequest();
        assertThat(read.method()).isEqualTo("GET");
        assertThat(read.path()).isEqualTo(HueRig.LIGHTS);
        assertThat(read.body()).isEmpty();
    }

    @Test
    void theGroupsStateShowsWhenItsSnapshotWasTakenAndOtherGroupsShowNone() throws Exception {
        assertThat(snapshotAt(Fx.ROOM_1)).as("before any snapshot").isNull();
        rig.kit.clock().advance(Duration.ofSeconds(5));
        Instant taken = rig.kit.clock().instant();

        snapshotOf(Fx.ROOM_1, AS_IS);

        assertThat(snapshotAt(Fx.ROOM_1)).isEqualTo(taken);
        assertThat(snapshotAt(Fx.ZONE_A)).isNull();
    }

    @Test
    void aSecondSnapshotMovesTheTimeAndARestoreDoesNotClearIt() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ZONE_A, AS_IS);
        rig.kit.clock().advance(Duration.ofSeconds(30));
        Instant second = rig.kit.clock().instant();
        snapshotOf(Fx.ZONE_A, AS_IS);
        assertThat(snapshotAt(Fx.ZONE_A)).isEqualTo(second);

        run(Fx.ZONE_A, new RestoreSpec(LENGTH), null);

        assertThat(snapshotAt(Fx.ZONE_A)).isEqualTo(second);
    }

    @Test
    void aSnapshotSurvivesARenameOfItsGroupBecauseItIsKeyedByTheBridgesId() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        Instant taken = snapshotAt(Fx.ROOM_1);

        rig.service.cacheChanged(Fx.changed(Fx.rename(10, "Den")));
        ResourceId den = Fx.group(HueKinds.ROOMS, "den");

        assertThat(snapshotAt(den)).isEqualTo(taken);
        assertThat(run(den, new RestoreSpec(LENGTH), null)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(lightPuts()).hasSize(4);
    }

    @Test
    void aReadTheBridgeRefusesKeepsNoSnapshotAndFailsTheCommand() throws Exception {
        rig.kit.fake().enqueueAt(HueRig.LIGHTS, FakeBridge.json(500, "{\"errors\":[],\"data\":[]}"));

        assertThat(problem(run(Fx.ROOM_1, new SnapshotSpec(), null)).type()).isEqualTo(ProblemType.DEVICE_ERROR);

        assertThat(snapshotAt(Fx.ROOM_1)).isNull();
        assertThat(problem(run(Fx.ROOM_1, new RestoreSpec(LENGTH), null)).extensions()).containsEntry("reason",
            "no-snapshot");
    }

    @Test
    void aSnapshotOfAGroupThatLeftTheBridgeFailsUnknownWithNoCall() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(11)));
        assertThat(problem(run(Fx.ZONE_A, new SnapshotSpec(), null)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }
}
