package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The dispatcher through a changing catalogue, on queues with no workers. */
class HueCommandsTest {

    private HueRig rig;
    private HueCommands commands;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.planning();
        commands = new HueCommands(rig.service, rig.queues, CapturingQueues.window(rig), 5);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void rename(String name) {
        rig.service.cacheChanged(Fx.changed(Fx.rename(10, name)));
    }

    private void assertUnknown(String key) {
        assertThatThrownBy(() -> commands.on("rooms", key, null, "c")).isInstanceOfSatisfying(
            CommandRejectedException.class, e -> assertThat(e.problem().type())
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE));
    }

    @Test
    void aRenamedRoomsOldKeyIs404TheNewKeyWorksAndARenameBackBringsTheOldOneBack() {
        String original = Fx.view().rooms().stream().filter(room -> room.id().equals(Fx.id(10))).findFirst()
            .orElseThrow().metadata().name();
        assertThat(rig.phase(commands.on("rooms", "room_1", null, "c"))).isEqualTo(CommandStatus.Phase.QUEUED);

        rename("Den");
        assertUnknown("room_1");
        assertThat(rig.phase(commands.on("rooms", "den", null, "c"))).isEqualTo(CommandStatus.Phase.QUEUED);

        rename(original);
        assertUnknown("den");
        assertThat(rig.phase(commands.on("rooms", "room_1", null, "c"))).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void aBrightnessStepTakesTheConfiguredStepUnlessTheBodyGivesOneAndCarriesItsDirectionAndFade()
            throws Exception {
        try (CapturingQueues capture = new CapturingQueues(rig)) {
            HueCommands configured = new HueCommands(rig.service, capture.queues, CapturingQueues.window(rig), 12);

            CommandId defaulted = configured.brightness("rooms", "room_1", BrightnessStepSpec.Direction.UP, null,
                "c");
            assertThat(capture.run(defaulted).spec())
                .isEqualTo(new BrightnessStepSpec(BrightnessStepSpec.Direction.UP, 12, null));
            assertThat(capture.run(defaulted).resource()).isEqualTo(Fx.ROOM_1);

            CommandId given = configured.brightness("zones", "zone_b", BrightnessStepSpec.Direction.DOWN,
                new JsonMapper().readTree("{\"step\":30,\"transitionMs\":400}"), "c");
            assertThat(capture.run(given).spec())
                .isEqualTo(new BrightnessStepSpec(BrightnessStepSpec.Direction.DOWN, 30, 400));
            assertThat(capture.run(given).resource()).isEqualTo(Fx.ZONE_B);
        }
    }

    @Test
    void deletingARampOnANameThatIsNotValidOrNotThereIs404() {
        assertThatThrownBy(() -> commands.deleteRamp("zones-and-rooms", "room_1", null))
            .isInstanceOf(CommandRejectedException.class);
        assertThatThrownBy(() -> commands.deleteRamp("rooms", "Not A Key!", null))
            .isInstanceOf(CommandRejectedException.class);
        assertThatThrownBy(() -> commands.deleteRamp("rooms", "attic", null))
            .isInstanceOfSatisfying(CommandRejectedException.class, e -> assertThat(e.problem().type())
                .isEqualTo(ProblemType.UNKNOWN_RESOURCE));
    }

    @Test
    void deletingWhereThereIsNoRampIsNoRampAndDeletingAQueuedRampCancelsIt() throws Exception {
        assertThat(commands.deleteRamp("rooms", "room_1", null))
            .isInstanceOf(RampCommands.Cancellation.NoRamp.class);

        commands.ramp("rooms", "room_1", new JsonMapper().readTree("{\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":50,"
            + "\"durationMs\":60000}"), "c");

        assertThat(commands.deleteRamp("rooms", "room_1", null))
            .isInstanceOf(RampCommands.Cancellation.Cancelled.class);
    }
}
