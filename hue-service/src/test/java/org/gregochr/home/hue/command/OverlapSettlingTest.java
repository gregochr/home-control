package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A command that succeeds on a group clears the settling values of every group that shares a light with it (and of
 * the home), because that group's lights changed under it. A group that shares none keeps its own.
 */
class OverlapSettlingTest {

    private static final Lighting OFF = Lighting.ofOn(false);

    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.running(TestPatience.SOCKET);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void succeed(ResourceId resource, HueSpec spec) throws Exception {
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
        CommandId id = rig.enqueue(resource, spec);
        assertThat(rig.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    private Object desiredLighting(ResourceId resource) {
        Map<String, Object> desired = rig.store.get(resource).desired();
        return desired == null ? null : desired.get("lighting");
    }

    @Test
    void anOffThatTheBridgeHasNotYetReportedLeavesASettlingValue() throws Exception {
        succeed(Fx.ZONE_A, new OffSpec(null));
        assertThat(desiredLighting(Fx.ZONE_A)).isEqualTo(OFF);
    }

    @Test
    void aSuccessOnARoomClearsTheSettlingOfTheZonesThatShareItsLights() throws Exception {
        succeed(Fx.ZONE_A, new OffSpec(null));
        succeed(Fx.ZONE_B, new OffSpec(null));
        assertThat(desiredLighting(Fx.ZONE_A)).as("zones A and B share no light").isEqualTo(OFF);
        assertThat(desiredLighting(Fx.ZONE_B)).isEqualTo(OFF);

        succeed(Fx.ROOM_1, new OffSpec(null));

        assertThat(desiredLighting(Fx.ZONE_A)).as("zone A shares light 1 with the room").isNull();
        assertThat(desiredLighting(Fx.ZONE_B)).as("zone B shares light 4 with the room").isNull();
        assertThat(desiredLighting(Fx.ROOM_1)).as("the room keeps its own").isEqualTo(OFF);
    }

    @Test
    void aGroupThatSharesNoLightWithTheRoomKeepsItsSettling() throws Exception {
        succeed(Fx.ZONE_C, new OffSpec(null));
        succeed(Fx.ROOM_1, new OffSpec(null));
        assertThat(desiredLighting(Fx.ZONE_C)).as("zone C shares no light with the room").isEqualTo(OFF);
    }

    @Test
    void aFailureClearsNothing() throws Exception {
        succeed(Fx.ZONE_A, new OffSpec(null));
        rig.kit.fake().enqueue(FakeBridge.json(400, "{\"errors\":[],\"data\":[]}"));
        CommandId id = rig.enqueue(Fx.ROOM_1, new OffSpec(null));
        assertThat(rig.outcome(id)).isInstanceOf(Outcome.Failed.class);
        assertThat(desiredLighting(Fx.ZONE_A)).isEqualTo(OFF);
    }

    @Test
    void aRecallSucceedingClearsTheOverlapToo() throws Exception {
        succeed(Fx.ZONE_C, new OffSpec(null));
        succeed(Fx.ZONE_A, new RecallSpec(org.gregochr.home.platform.core.ResourceKey.of("zone_a_scene_8"),
            RecallMode.ACTIVE, null, null));
        assertThat(desiredLighting(Fx.ZONE_C)).as("zone C shares light 5 with zone A").isNull();
    }

    @Test
    void theHomeOverlapsEveryGroup() {
        assertThat(rig.service.catalogue().orElseThrow().overlap().of(HueKinds.HOME)).containsExactlyInAnyOrder(
            Fx.ROOM_1, Fx.ZONE_A, Fx.ZONE_B, Fx.ZONE_C);
    }
}
