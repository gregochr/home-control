package org.gregochr.home.sonos.command;

import java.util.Collection;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;

/** The real reload queue, with a switch that says a ramp covers any room, on top of what the queues say. */
final class SwitchedRamps implements ReloadQueue {

    private final ReloadQueue real;
    private final BooleanSupplier ramp;

    SwitchedRamps(CommandQueues queues, BooleanSupplier ramp) {
        this.real = new QueuedReloads(queues);
        this.ramp = ramp;
    }

    @Override
    public Optional<CommandId> enqueue(ResourceId room, ReloadSpec spec) {
        return real.enqueue(room, spec);
    }

    @Override
    public boolean rampCovers(Catalogue catalogue, Collection<PlayerId> players) {
        return ramp.getAsBoolean() || real.rampCovers(catalogue, players);
    }
}
