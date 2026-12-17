package org.gregochr.home.sonos.api;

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
}
