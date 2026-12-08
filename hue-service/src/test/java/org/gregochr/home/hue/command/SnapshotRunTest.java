package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.GroupState;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;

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

    /** Reads the lights with the change, runs a snapshot of room 1 (lights 1 to 4) and returns what it came to. */
    private Outcome snapshotRoom1(Consumer<ArrayNode> change) throws Exception {
        rig.kit.fake().enqueueAt(HueRig.LIGHTS, FakeBridge.json(200, lightsRead(change)));
        return run(Fx.ROOM_1, new SnapshotSpec(), null);
    }

    private void assertNotKept(Outcome outcome, String failedStep) throws Exception {
        Problem problem = problem(outcome);
        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_ERROR);
        assertThat(problem.extensions()).containsEntry("failedStep", failedStep);
        assertThat(problem.detail()).doesNotContain(Fx.id(101));
        assertThat(snapshotAt(Fx.ROOM_1)).as("nothing was kept").isNull();
        assertThat(problem(run(Fx.ROOM_1, new RestoreSpec(LENGTH), null)).extensions()).containsEntry("reason",
            "no-snapshot");
    }

    @Test
    void aLightOfTheGroupThatTheReadLacksFailsTheSnapshotKeepsNoneAndAsksForOneReconciliation() throws Exception {
        assertNotKept(snapshotRoom1(Fx.remove(101)), "light/light_2");

        assertThat(rig.refreshes).as("the cache holds a light the bridge no longer has").hasValue(1);
    }

    @Test
    void severalMissingLightsAskForOnlyOneReconciliation() throws Exception {
        assertNotKept(snapshotRoom1(Fx.remove(101, 102)), "light/light_2");

        assertThat(rig.refreshes).hasValue(1);
    }

    @Test
    void aLightOfTheGroupThatIsMalformedFailsTheSnapshotAndKeepsNone() throws Exception {
        Outcome outcome = snapshotRoom1(data -> Fx.find(data, 101).putArray("dimming").add(1));

        assertNotKept(outcome, "light/light_2");
        assertThat(rig.refreshes).as("the light is listed, only unreadable: the cache is not stale").hasValue(0);
    }

    @Test
    void aLightOfTheGroupWithNoOnStateFailsTheSnapshotInsteadOfCountingAsOff() throws Exception {
        assertNotKept(snapshotRoom1(data -> Fx.find(data, 101).remove("on")), "light/light_2");
        assertNotKept(snapshotRoom1(data -> Fx.find(data, 101).putObject("on").putNull("on")), "light/light_2");
        assertThat(rig.refreshes).as("a light without an on state is listed, so the cache is not stale").hasValue(0);
    }

    @Test
    void whenSeveralLightsCannotBeReadTheFailedStepNamesTheFirstByKeyNotByHueId() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.rename(101, "Zed")));

        assertNotKept(snapshotRoom1(Fx.remove(103, 101)), "light/light_4");
    }

    @Test
    void anUnreadableLightWithNoKeyIsNamedByItsOpaqueId() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.rename(101, "!!!")));

        Problem problem = problem(snapshotRoom1(Fx.remove(101)));

        assertThat(problem.extensions().get("failedStep")).asString().matches("light/[0-9a-f]{16}");
    }

    @Test
    void aSnapshotThatCannotBeReadKeepsTheEarlierOneAndARestoreStillUsesIt() throws Exception {
        acceptEveryLight();
        snapshotOf(Fx.ROOM_1, AS_IS);
        Instant first = snapshotAt(Fx.ROOM_1);
        rig.kit.clock().advance(Duration.ofSeconds(30));

        Problem problem = problem(snapshotRoom1(Fx.remove(101)));

        assertThat(problem.extensions()).containsEntry("failedStep", "light/light_2");
        assertThat(snapshotAt(Fx.ROOM_1)).as("the earlier snapshot stays").isEqualTo(first);
        assertThat(run(Fx.ROOM_1, new RestoreSpec(LENGTH), null)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(lightPuts()).as("all four lights of the earlier snapshot were put back").hasSize(4);
    }

    @Test
    void aLightOutsideTheGroupThatCannotBeReadDoesNotMatter() throws Exception {
        assertThat(snapshotRoom1(Fx.remove(104, 105))).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(snapshotAt(Fx.ROOM_1)).isNotNull();
    }

    @Test
    void aSnapshotOfAGroupThatLeftTheBridgeFailsUnknownWithNoCall() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(11)));
        assertThat(problem(run(Fx.ZONE_A, new SnapshotSpec(), null)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }
}
