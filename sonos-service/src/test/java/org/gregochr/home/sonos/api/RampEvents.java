package org.gregochr.home.sonos.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
}
