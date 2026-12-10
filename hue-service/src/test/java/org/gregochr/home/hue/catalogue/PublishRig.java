package org.gregochr.home.hue.catalogue;

import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;

/** A real store and queues for a catalogue service. */
final class PublishRig {

    final StateStore store;
    final CommandQueues queues;
    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);

    PublishRig() {
        this.store = new StateStore(HueKinds.SERVICE, clock, scheduler, UUID.randomUUID());
        this.queues = queuesOn(store);
    }

    /** Queues, with no worker and an executor that must never run, over another store. */
    private CommandQueues queuesOn(StateStore onStore) {
        return new CommandQueues(new QueueDependencies(onStore, clock, scheduler, (command, context) -> {
            throw new AssertionError("No command runs here");
        }, new HueFamilyProjection(), (resource, cached) -> false, new LivenessRegistry(),
        Thread.ofVirtual().factory(), UUID::randomUUID, clock.ticker()));
    }

    /** Queues over a store of their own, for a service that must not share the rig's. */
    CommandQueues freshQueues() {
        return queuesOn(new StateStore(HueKinds.SERVICE, clock, scheduler, UUID.randomUUID()));
    }
}
