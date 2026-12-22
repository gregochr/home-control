package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.command.Outcome;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ObjectNode;

/**
 * A restore leaves nothing in {@code desired} once it has sent its calls (STEP-10 3): a command that reads the state
 * during the fade must see what the bridge reports, not the state before the restore.
 */
class BrightnessStepRestoreTest extends RestoreTestBase {

    private static final String ROOM_PATH = HueRig.groupedPath(20);

    /** A restore from off whose fade the bridge has started to report: the room is on. */
    private void restoreFromOff() throws Exception {
        acceptEveryLight();
        rig.kit.fake().serveAlways(ROOM_PATH, FakeBridge.json(200, HueRig.OK));
        snapshotOf(Fx.ROOM_1, AS_IS);
        rig.service.cacheChanged(Fx.changed(data -> ((ObjectNode) Fx.find(data, 20).path("on")).put("on", false)));
        assertThat(rig.outcome(rig.enqueue(Fx.ROOM_1, new RestoreSpec(LENGTH))))
            .isEqualTo(new Outcome.Succeeded(false, null));
        rig.service.cacheChanged(Fx.view());
    }

    private String onlyRoomBody() {
        assertThat(rig.kit.fake().requestsTo(ROOM_PATH)).hasSize(1);
        return rig.kit.fake().requestsTo(ROOM_PATH).get(0).body();
    }

    @Test
    void aRestoreLeavesNoSettlingValueBehind() throws Exception {
        restoreFromOff();
        assertThat(rig.store.get(Fx.ROOM_1).desired()).isNull();
    }

    @Test
    void anUpDuringTheFadeSendsADelta() throws Exception {
        restoreFromOff();

        rig.outcome(rig.enqueue(Fx.ROOM_1, new BrightnessStepSpec(BrightnessStepSpec.Direction.UP, 5, null)));

        assertThat(onlyRoomBody()).isEqualTo("{\"dimming_delta\":{\"action\":\"up\",\"brightness_delta\":5}}");
    }

    @Test
    void aToggleDuringTheFadeTurnsTheRoomOff() throws Exception {
        restoreFromOff();

        rig.outcome(rig.enqueue(Fx.ROOM_1, new ToggleSpec(null)));

        assertThat(onlyRoomBody()).isEqualTo("{\"on\":{\"on\":false}}");
    }
}
