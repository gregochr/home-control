package org.gregochr.home.sonos.room;

import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.ReportedOnlineAvailability;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;

/** A real store and queues for the room assembler. */
final class PublishRig {

    final StateStore store;
    final CommandQueues queues;
    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);

    PublishRig() {
        this.store = new StateStore(SonosKinds.SERVICE, clock, scheduler, UUID.randomUUID());
        this.queues = queuesOn(store);
    }

    private CommandQueues queuesOn(StateStore onStore) {
        return new CommandQueues(new QueueDependencies(onStore, clock, scheduler, (command, context) -> {
            throw new AssertionError("No command runs here");
        }, new SonosFamilyProjection(), new ReportedOnlineAvailability(), new LivenessRegistry(),
        Thread.ofVirtual().factory(), UUID::randomUUID, clock.ticker()));
    }

    /** Queues over a store of their own, for an assembler that must not share the rig's. */
    CommandQueues freshQueues() {
        return queuesOn(new StateStore(SonosKinds.SERVICE, clock, scheduler, UUID.randomUUID()));
    }
}
