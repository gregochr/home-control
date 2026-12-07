package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Runs the commands the Sonos service queues. Before it takes any lock it checks that the room is still in the
 * catalogue and awake; each command then takes the locks and makes the device calls of its runner. A wait for a
 * lock that runs out is a {@code device-timeout} with {@code reason: lock-wait}, and never counts towards a speaker
 * being offline. An interrupt is passed on to the platform.
 */
public final class SonosExecutor implements CommandExecutor {

    private final RoomStates states;
    private final Duration relativeLockWait;
    private final TransportRunner transports;
    private final VolumeRunner volumes;
    private final GroupVolumeRunner groupVolumes;

    /**
     * Creates the executor.
     *
     * @param transport the speakers
     * @param states the assembler, for the catalogue and reported fixed output
     * @param locks the household's locks
     * @param queues the platform's queues, which the executor reaches only when a command runs
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Supplier<CommandQueues> queues) {
        this(transport, states, locks, queues, Run.RELATIVE_LOCK_WAIT);
    }

    /**
     * Creates the executor with the longest a relative command waits for locks given, for tests.
     *
     * @param transport the device calls
     * @param states the assembler
     * @param locks the household's locks
     * @param queues the platform's queues, which the executor reaches only when a command runs
     * @param relativeLockWait the longest a relative command waits for locks before its first device call
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Supplier<CommandQueues> queues, Duration relativeLockWait) {
        this.relativeLockWait = relativeLockWait;
        this.states = states;
        this.transports = new TransportRunner(transport, locks);
        this.volumes = new VolumeRunner(transport, states, locks);
        this.groupVolumes = new GroupVolumeRunner(transport, states, locks, queues);
    }

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException {
        Optional<Catalogue.RoomEntry> room = states.catalogue().room(context.resource().key());
        if (room.isEmpty()) {
            return DeviceOutcomes.gone();
        }
        if (room.get().sleeping()) {
            return DeviceOutcomes.asleep();
        }
        Run run = Run.of(command, context, room.get(), relativeLockWait);
        try {
            return switch ((SonosSpec) command.spec()) {
                case TransportSpec spec -> transports.run(run, spec);
                case SetVolumeSpec spec -> volumes.set(run, spec);
                case VolumeStepSpec spec -> volumes.step(run, spec);
                case GroupVolumeSpec spec -> groupVolumes.run(run, spec);
            };
        } catch (HouseholdLocks.LockWaitException e) {
            return DeviceOutcomes.lockWait();
        }
    }
}
