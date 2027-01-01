package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.SonosSettings;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A command counts against its rooms when the queue accepts it, and a command the queue refuses does not. */
class RejectedCommandCountTest {

    private static final String RAMP =
        "{\"rampKey\":\"r1\",\"curve\":\"linear\",\"from\":40,\"to\":20,\"durationMs\":5000}";

    /** As many as a queue holds. */
    private static final int FULL = 16;

    /** Settings that name a default coordinator, which the group toggle needs. */
    private static final SonosSettings TOGGLING = TestSettings.of(2, 60, Map.of(), "room_1", Map.of(), Map.of());

    /** A held worker and the last of the commands waiting behind it. */
    private record Filled(CheckedExecutor.Parked parked, CommandId last) {
    }

    private static CommandId post(RelayRig relay, String endpoint) {
        SonosCommands commands = relay.commands;
        return switch (endpoint) {
            case "transport" -> commands.transport("room_1", TransportSpec.Action.PAUSE, "test");
            case "ramp" -> commands.ramp("room_1", Bodies.json(RAMP), "test");
            case "group" -> commands.group("room_1", Bodies.json("{\"to\":\"room_2\"}"), "test");
            case "ungroup" -> commands.ungroup("room_1", "test");
            case "toggle" -> commands.groupToggle("room_2", "test");
            case "favourite" -> commands.favourite("room_1", RelayRig.ALIAS, null, "test");
            default -> commands.stream("room_1",
                Bodies.json("{\"url\":\"http://stream.example.com/a.mp3\",\"title\":\"A\"}"), "test");
        };
    }

    /** The rooms an endpoint counts: the toggle and the group name two. */
    private static List<BooleanSupplier> stamps(RelayRig relay) {
        return List.of(relay.counts.unchanged(RelayScript.player(1)), relay.counts.unchanged(RelayScript.player(2)));
    }

    /** Holds the worker of an endpoint's room and fills its queue, with commands that count against nothing. */
    private static Filled fill(RelayRig relay, String endpoint) throws Exception {
        int room = "toggle".equals(endpoint) ? 2 : 1;
        CheckedExecutor.Parked parked = relay.rig.checks.parkNextOn(relay.rig.room(room).path());
        relay.commands.mute("room_" + room, MuteSpec.Action.TOGGLE, "test");
        parked.awaitEntered();
        CommandId last = null;
        for (int i = 0; i < FULL; i++) {
            last = relay.commands.mute("room_" + room, MuteSpec.Action.TOGGLE, "test");
        }
        return new Filled(parked, last);
    }

    @ParameterizedTest
    @ValueSource(strings = {"transport", "ramp", "group", "ungroup", "toggle", "favourite", "stream"})
    void aCommandRefusedByAFullQueueCountsAgainstNothing(String endpoint) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(TOGGLING, 1, 2))) {
            relay.rig.sonos.publish(Topologies.of(2, 1, 2));
            Filled full = fill(relay, endpoint);
            List<BooleanSupplier> before = stamps(relay);

            assertThatThrownBy(() -> post(relay, endpoint)).isInstanceOfSatisfying(CommandRejectedException.class,
                refused -> assertThat(refused.problem().type()).isEqualTo(ProblemType.QUEUE_FULL));

            assertThat(before).allMatch(BooleanSupplier::getAsBoolean);
            full.parked().release();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"transport", "ramp", "group", "ungroup", "toggle", "favourite", "stream"})
    void aCommandRefusedByAShutdownCountsAgainstNothing(String endpoint) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(TOGGLING, 1, 2))) {
            relay.rig.sonos.publish(Topologies.of(2, 1, 2));
            List<BooleanSupplier> before = stamps(relay);
            relay.rig.queues.shutdown(Duration.ofMillis(100));

            assertThatThrownBy(() -> post(relay, endpoint)).isInstanceOfSatisfying(CommandRejectedException.class,
                refused -> assertThat(refused.problem().type()).isEqualTo(ProblemType.SHUTTING_DOWN));

            assertThat(before).allMatch(BooleanSupplier::getAsBoolean);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"transport", "ramp", "group", "ungroup", "toggle", "favourite", "stream"})
    void anAcceptedCommandCounts(String endpoint) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(TOGGLING, 1, 2))) {
            relay.rig.sonos.publish(Topologies.of(2, 1, 2));
            List<BooleanSupplier> before = stamps(relay);

            post(relay, endpoint);

            assertThat(before).anyMatch(stamp -> !stamp.getAsBoolean());
        }
    }

    @Test
    void theCommandIsCountedBeforeItFirstRuns() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            BooleanSupplier before = relay.counts.unchanged(RelayScript.player(1));
            List<Boolean> seen = new CopyOnWriteArrayList<>();
            relay.rig.sonos.onCall(call -> {
                if ("pause(1)".equals(call)) {
                    seen.add(before.getAsBoolean());
                }
            });

            relay.rig.await(relay.commands.transport("room_1", TransportSpec.Action.PAUSE, "test"));

            assertThat(seen).containsExactly(false);
        }
    }

    @Test
    void aRePostOfARampCountsNothing() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1))) {
            CommandId first = relay.commands.ramp("room_1", Bodies.json(RAMP), "test");
            BooleanSupplier since = relay.counts.unchanged(RelayScript.player(1));

            CommandId again = relay.commands.ramp("room_1", Bodies.json(RAMP), "test");

            assertThat(again).isEqualTo(first);
            assertThat(since.getAsBoolean()).isTrue();
        }
    }

    @Test
    void aRoomOwedItsMusicIsStillStartedAfterAPlayThatTheQueueRefused() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            relay.shows(1, TransportState.STOPPED, RelayRig.URI);
            RelayRoom room = relay.plays.rooms().of(RelayScript.player(1));
            Debts.owe(relay, RelayScript.player(1), RelayKeys.listed());
            Filled full = fill(relay, "favourite");
            assertThatThrownBy(() -> post(relay, "favourite")).isInstanceOf(CommandRejectedException.class);
            full.parked().release();
            relay.rig.await(full.last());
            relay.rig.sonos.clearCalls();

            // The refused press was a press all the same: it has its ten seconds.
            relay.advance(Duration.ofSeconds(10));
            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,own,play)");
        }
    }
}
