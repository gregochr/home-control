package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The dispatcher through a changing catalogue, on queues with no workers. */
class HueCommandsTest {

    private HueRig rig;
    private HueCommands commands;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.planning();
        commands = new HueCommands(rig.service, rig.queues);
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
}
