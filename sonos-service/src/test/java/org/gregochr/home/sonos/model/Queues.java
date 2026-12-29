package org.gregochr.home.sonos.model;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.ReportedOnlineAvailability;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.sonos.command.ReloadSpec;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.room.SonosFamilyProjection;
import org.gregochr.home.sonos.room.SonosKinds;

/** What the real queues are built from, on the world's clock. */
final class Queues {

    private Queues() {
    }

    static QueueDependencies dependencies(World world, CommandExecutor executor) {
        AtomicLong ids = new AtomicLong();
        return new QueueDependencies(
            new StateStore(SonosKinds.SERVICE, world.clock, world.ticker, world.scheduler, new UUID(1, 1)),
            world.clock, world.scheduler, executor, new SonosFamilyProjection(), new ReportedOnlineAvailability(),
            new LivenessRegistry(), Thread.ofVirtual().factory(), () -> new UUID(2, ids.incrementAndGet()),
            world.ticker);
    }

    /** The executor, telling the fake speakers whose command their calls are. */
    static CommandExecutor marking(ModelTransport transport, SonosExecutor executor) {
        return (command, context) -> {
            transport.reloading = ReloadSpec.CLIENT.equals(command.clientId());
            transport.running = command.id();
            try {
                return executor.execute(command, context);
            } finally {
                transport.reloading = false;
            }
        };
    }
}
