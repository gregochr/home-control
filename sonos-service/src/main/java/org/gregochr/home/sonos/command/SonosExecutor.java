package org.gregochr.home.sonos.command;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.platform.core.time.Waiter;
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

    /** How long the executor lets things take, for tests to shorten. */
    public record Timing(Duration relativeLockWait, Duration verifyCap) {

        /** The production values: a relative command waits 5 s for locks, and a regroup is verified for up to 2 s. */
        public static final Timing DEFAULT = new Timing(Run.RELATIVE_LOCK_WAIT, Duration.ofSeconds(2));
    }

    private final RoomStates states;
    private final Duration relativeLockWait;
    private final CommandRunners runners;

    /**
     * Creates the executor with the production timings.
     *
     * @param transport the speakers
     * @param states the assembler, for the catalogue and reported fixed output
     * @param locks the household's locks
     * @param queues the platform's queues, which the executor reaches only when a command runs
     * @param refreshFavourites asks the favourites cache for one coalesced read, for a favourite found gone
     * @param clock the platform's clock, for the waits between a regroup's verifying reads
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Supplier<CommandQueues> queues, Runnable refreshFavourites, Clock clock) {
        this(transport, states, locks, queues, refreshFavourites, new ClockWaiter(clock), Timing.DEFAULT);
    }

    /**
     * Creates the executor with its timings given, for tests.
     *
     * @param transport the device calls
     * @param states the assembler
     * @param locks the household's locks
     * @param queues the platform's queues, which the executor reaches only when a command runs
     * @param refreshFavourites asks the favourites cache for one coalesced read
     * @param waiter how a regroup's verifying reads wait between polls
     * @param timing the longest a relative command waits for locks, and how long a regroup is verified for
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Supplier<CommandQueues> queues, Runnable refreshFavourites, Waiter waiter, Timing timing) {
        this.relativeLockWait = timing.relativeLockWait();
        this.states = states;
        this.runners = new CommandRunners(transport, states, locks, queues, refreshFavourites, waiter,
            timing.verifyCap());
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
            return runners.run(run, (SonosSpec) command.spec());
        } catch (HouseholdLocks.LockWaitException e) {
            return DeviceOutcomes.lockWait();
        }
    }
}
