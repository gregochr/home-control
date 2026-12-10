package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** A portable that is asleep when the service starts: 503 if the owner pinned it, 404 until it wakes if not. */
class PinnedSleepingPortableTest {

    @Test
    void aPinnedPortableAsleepAtStartupAnswers503AndAnUnpinnedOneAnswers404() {
        Topology visible = Topologies.of(1, 1);
        Topology asleep = new Topology(visible.players(), visible.groups(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(2), VanishedDevice.SLEEPING_REASON)), 1);
        SonosSettings pinned = TestSettings.pinned(Map.of("move", FakeIds.player(2).hashed()), Map.of());
        try (SonosRig pinnedRig = SonosRig.empty(pinned); SonosRig plainRig = SonosRig.empty()) {
            pinnedRig.sonos.publish(asleep);
            plainRig.sonos.publish(asleep);

            assertThatThrownBy(() -> pinnedRig.commands.transport("move", TransportSpec.Action.PLAY, "rig"))
                .isInstanceOf(CommandRejectedException.class).extracting(
                    e -> ((CommandRejectedException) e).problem().type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThatThrownBy(() -> plainRig.commands.transport("move", TransportSpec.Action.PLAY, "rig"))
                .isInstanceOf(CommandRejectedException.class).extracting(
                    e -> ((CommandRejectedException) e).problem().type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        }
    }
}
