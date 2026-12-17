package org.gregochr.home.sonos.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.room.Catalogue.RoomEntry;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Topology;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** The command events a real ramp makes, caught from the state store for the provider tests. */
final class RampEvents {

    private RampEvents() {
    }

    /**
     * Waits for the ramp to be installed, then runs {@code cause} and returns the command event of the ramp cancelled
     * for {@code reason}, as liminal's client saw it.
     */
    static Event cancellation(StateStore store, CommandQueues queues, ResourceId room, CommandId ramp,
            CancelReason reason, String client, Runnable cause) throws InterruptedException {
        Eventually.await("the ramp to be installed", () -> queues.ledger().ramp(room).isPresent());
        String resource = room.path();
        return EventProbe.firstMatching(store, cause,
            event -> event.type() == EventType.COMMAND && resource.equals(event.resource())
                && event.data() instanceof CommandEventData sent && sent.commandId().equals(ramp.toString())
                && sent.status() == CommandEventStatus.CANCELLED && sent.cancelReason() == reason
                && client.equals(sent.clientId()));
    }

    /**
     * Posts a ramp on the room as {@code client} does, waits for it to install, pauses the room as another client, and
     * returns the command event of the ramp, which that pause cancelled.
     */
    static Event cancelledByPause(MockMvc mvc, StateStore store, CommandQueues queues, ResourceId room, String client)
        throws Exception {
        MvcResult accepted = mvc.perform(post("/v1/rooms/lounge/ramp").header("X-Client-Id", client)
            .contentType("application/json").content("{\"rampKey\":\"sleep-9f2c1e\",\"curve\":\"logarithmic\","
                + "\"from\":40,\"to\":0,\"durationMs\":2100000,\"thenOff\":true}"))
            .andExpect(status().isAccepted()).andReturn();
        CommandId ramp = CommandId.parse(JsonPath.<String>read(accepted.getResponse().getContentAsString(),
            "$.commandId")).orElseThrow();
        return cancellation(store, queues, room, ramp, CancelReason.PAUSED, client, () -> {
            try {
                mvc.perform(post("/v1/rooms/lounge/pause").header("X-Client-Id", "deck"))
                    .andExpect(status().isAccepted());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /**
     * Runs a real ramp of {@code client} on a rig with a manual clock, takes its speaker offline, moves the clock past
     * the end of the ramp and its grace, and returns the command event of the ramp, which that cancelled
     * {@code device-offline}. The rig is closed again.
     */
    static Event cancelledOffline(String client) throws InterruptedException {
        SonosRig rig = SonosRig.ramping(1);
        try {
            rig.sonos.volumeOf(1, 40);
            rig.sonos.report(1, Bodies.volume(40));
            nameTheRoomLounge(rig);
            RoomEntry entry = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow();
            ResourceId room = rig.room(1);
            rig.commands.ramp(entry.key().value(), Bodies.json("""
                {"rampKey":"sleep-9f2c1e","curve":"logarithmic","from":40,"to":0,"durationMs":20000}"""), client);
            Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(room).isPresent());
            RampPump.advance(rig, 1, 3);
            return EventProbe.firstMatching(rig.store, () -> {
                rig.store.update(room, state -> state.withReported(RoomState.asleep(entry.id())));
                RampPump.advance(rig, 1, 90);
            }, EventProbe.command(room.path(), "ramp", CommandEventStatus.CANCELLED, client));
        } finally {
            rig.close();
        }
    }

    /** Publishes the rig's only player under the name the liminal pact's example uses, and waits for the service. */
    private static void nameTheRoomLounge(SonosRig rig) {
        Topology now = rig.sonos.topology().orElseThrow();
        List<Player> renamed = now.players().stream()
            .map(player -> new Player(player.id(), "Lounge", player.address(), player.bootSeq())).toList();
        rig.sonos.publish(new Topology(renamed, now.groups(), now.nonRooms(), now.vanished(), now.readSeq() + 1));
        Eventually.await("the room to be called lounge", () -> rig.states.catalogue().roomOf(FakeIds.player(1))
            .filter(room -> "lounge".equals(room.key().value())).isPresent());
    }
}
