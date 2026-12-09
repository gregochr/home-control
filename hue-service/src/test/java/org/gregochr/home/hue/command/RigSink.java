package org.gregochr.home.hue.command;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.DeviceSink;
import org.gregochr.home.hue.catalogue.HueAvailability;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.time.Scheduler;

/** Where the rig's catalogue service sends registrations, reports and occurrences: the queues and the store. */
final class RigSink implements DeviceSink {

    private final AtomicReference<CommandQueues> queues;
    private final StateStore store;

    RigSink(AtomicReference<CommandQueues> queues, StateStore store) {
        this.queues = queues;
        this.store = store;
    }

    /** The platform's queues for the rig, on its manual clock and scheduler, with the executor and availability. */
    static CommandQueues queues(BridgeKit kit, StateStore store, Scheduler scheduler, HueExecutor executor,
            CatalogueService service) {
        return new CommandQueues(new QueueDependencies(store, kit.clock(), scheduler, executor,
            new HueFamilyProjection(), new HueAvailability(service), new LivenessRegistry(),
            Thread.ofVirtual().factory(), UUID::randomUUID, kit.clock().ticker()));
    }

    @Override
    public void register(ResourceId resource) {
        queues.get().register(resource);
    }

    @Override
    public void report(ResourceId resource, Object reported) {
        queues.get().updateReported(resource, reported);
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        store.publishOccurrence(resource, data);
    }
}
