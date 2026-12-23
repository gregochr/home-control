package org.gregochr.home.sonos.config;

import java.time.Duration;
import java.util.Collection;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.command.RampCover;
import org.gregochr.home.sonos.command.ReloadQueue;
import org.gregochr.home.sonos.command.ReloadSpec;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The relay's reloads on the service's command queues. */
public final class QueuedReloads implements ReloadQueue {

    private static final Logger LOG = LoggerFactory.getLogger(QueuedReloads.class);

    private final CommandQueues queues;

    /**
     * Creates it.
     *
     * @param queues the platform's command queues
     */
    public QueuedReloads(CommandQueues queues) {
        this.queues = queues;
    }

    @Override
    public Optional<CommandId> enqueue(ResourceId room, ReloadSpec spec) {
        try {
            return Optional.of(queues.enqueue(room, spec, ReloadSpec.CLIENT));
        } catch (CommandRejectedException refused) {
            return Optional.empty();
        }
    }

    @Override
    public void await(CommandId id, Duration patience) throws InterruptedException {
        try {
            queues.ledger().await(id, patience).get(patience.toNanos(), TimeUnit.NANOSECONDS);
        } catch (ExecutionException | TimeoutException e) {
            LOG.warn("A reload did not finish while shutting down");
        }
    }

    @Override
    public boolean rampCovers(Catalogue catalogue, Collection<PlayerId> players) {
        return RampCover.covers(catalogue, players, room -> RampCommands.ramp(queues, room));
    }
}
