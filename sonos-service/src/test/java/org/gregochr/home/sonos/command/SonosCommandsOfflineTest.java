package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** A command for a room whose speaker is known to be offline is a 503 at once, and nothing is queued. */
class SonosCommandsOfflineTest {

    private static final String CLIENT = "a";

    private static Arguments command(String name, BiConsumer<SonosRig, String> call) {
        return Arguments.of(Named.of(name, call));
    }

    static Stream<Arguments> commands() {
        return Stream.of(
            command("stream", (rig, room) -> rig.commands.stream(room,
                Bodies.json("{\"url\":\"http://h.example.com/a\",\"title\":\"T\"}"), CLIENT)),
            command("volume step", (rig, room) -> rig.commands.volumeStep(room, VolumeStepSpec.Direction.UP, CLIENT)),
            command("group volume", (rig, room) -> rig.commands.groupVolume(room, Bodies.value(20), CLIENT)),
            command("group toggle", (rig, room) -> rig.commands.groupToggle(room, CLIENT)),
            command("ungroup", (rig, room) -> rig.commands.ungroup(room, CLIENT)),
            command("ramp", (rig, room) -> rig.commands.ramp(room, Bodies.json(
                "{\"rampKey\":\"r1\",\"curve\":\"linear\",\"from\":30,\"to\":10,\"durationMs\":60000}"), CLIENT)));
    }

    @ParameterizedTest
    @MethodSource("commands")
    void anOfflineRoomIs503AndNothingIsQueued(BiConsumer<SonosRig, String> call) throws Exception {
        try (SonosRig rig = SonosRig.empty(TestSettings.of(3, 60, Map.of(), "room_2", Map.of(), Map.of()))) {
            rig.sonos.publish(Topologies.groups(1, new int[] {1}, new int[] {2}, new int[] {3}));
            rig.sonos.statusOf(1, false, false);

            ProblemType refused = null;
            try {
                call.accept(rig, "room_1");
            } catch (CommandRejectedException e) {
                refused = e.problem().type();
            }

            assertThat(refused).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rig.queues.outcomes().recent(null, CLIENT, 100)).isEmpty();
        }
    }
}
