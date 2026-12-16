package org.gregochr.home.hue.command;

import java.util.UUID;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HueAvailability;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.time.Scheduler;

/** The platform's queues for a {@link HueRig}, on its manual clock and scheduler. */
final class HueRigQueues {

    private HueRigQueues() {
    }

    static CommandQueues of(BridgeKit kit, StateStore store, Scheduler scheduler, HueExecutor executor,
            CatalogueService service) {
        return new CommandQueues(dependencies(kit, store, scheduler, executor, service));
    }

    static QueueDependencies dependencies(BridgeKit kit, StateStore store, Scheduler scheduler,
            HueExecutor executor, CatalogueService service) {
        return new QueueDependencies(store, kit.clock(), scheduler, executor,
            new HueFamilyProjection(), new HueAvailability(service), new LivenessRegistry(),
            Thread.ofVirtual().factory(), UUID::randomUUID, kit.clock().ticker());
    }
}
