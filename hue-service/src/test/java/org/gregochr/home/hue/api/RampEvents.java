package org.gregochr.home.hue.api;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.RampState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.EventProbe;
import org.gregochr.home.platform.core.testing.Eventually;

/** The command events a real ramp makes, caught from the state store for the provider tests. */
final class RampEvents {

    private RampEvents() {
    }

    /**
     * Waits for the ramp's first call to land, so that the watch looks at its room, then runs {@code cause} and
     * returns the command event of the ramp cancelled for {@code reason}, as liminal's client saw it.
     */
    static Event cancellation(StateStore store, CommandQueues queues, ResourceId room, CommandId ramp,
            CancelReason reason, Runnable cause) throws InterruptedException {
        Eventually.await("the ramp's first call to land, so that the watch looks at the room",
            () -> queues.ledger().ramp(room).map(RampView::armed).orElse(false));
        String resource = room.path();
        return EventProbe.firstMatching(store, cause,
            event -> event.type() == EventType.COMMAND && resource.equals(event.resource())
                && event.data() instanceof CommandEventData sent && sent.commandId().equals(ramp.toString())
                && sent.status() == CommandEventStatus.CANCELLED && sent.cancelReason() == reason
                && LiminalPactData.LIMINAL.equals(sent.clientId()));
    }

    /** Publishes {@code data} as the liminal ramp's command event on the room, and returns it as the store made it. */
    static Event published(StateStore store, ResourceId room, CommandEventData data) throws InterruptedException {
        return EventProbe.firstMatching(store, () -> store.publishCommand(room, data),
            event -> event.type() == EventType.COMMAND && room.path().equals(event.resource())
                && event.data() instanceof CommandEventData sent && sent.commandId().equals(LiminalPactData.COMMAND_ID)
                && sent.status() == data.status() && sent.cancelReason() == data.cancelReason());
    }

    /** The state event of a room that now has the ramp; the ramp is taken out again before the interaction ends. */
    static Event withRamp(StateStore store, ResourceId room, RampState ramp) throws InterruptedException {
        try {
            return EventProbe.firstMatching(store, () -> store.update(room, state -> state.withRamp(ramp)),
                EventProbe.state(room.path(), state -> state.ramp() != null));
        } finally {
            store.update(room, state -> state.withRamp(null));
        }
    }
}
