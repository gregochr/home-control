package org.gregochr.home.sonos.config;

import java.util.Collection;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.command.RampCover;
import org.gregochr.home.sonos.command.ReloadQueue;
import org.gregochr.home.sonos.command.ReloadSpec;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;

/** The relay's reloads on the service's command queues. */
public final class QueuedReloads implements ReloadQueue {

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
    public boolean unfinished(CommandId command) {
        return queues.status(command).filter(status -> status.phase() != CommandStatus.Phase.FINAL).isPresent();
    }

    @Override
    public boolean rampCovers(Catalogue catalogue, Collection<PlayerId> players) {
        return RampCover.covers(catalogue, players, room -> RampCommands.ramp(queues, room),
            room -> queues.ledger().reads(room).rampAccepted());
    }
}
