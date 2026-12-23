package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.time.Deadline;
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
     * @param refreshFavourites asks the favourites cache for one coalesced read, for a favourite found gone
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Runnable refreshFavourites) {
        this(transport, states, locks, refreshFavourites, new ClockWaiter(), Timing.DEFAULT,
            SonosRampSettings.DEFAULT);
    }

    /**
     * Creates the executor with the production timings and the ramp settings given.
     *
     * @param transport the speakers
     * @param states the assembler, for the catalogue and reported fixed output
     * @param locks the household's locks
     * @param refreshFavourites asks the favourites cache for one coalesced read, for a favourite found gone
     * @param ramp the ramp limits
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Runnable refreshFavourites, SonosRampSettings ramp) {
        this(transport, states, locks, refreshFavourites, new ClockWaiter(), Timing.DEFAULT, ramp);
    }

    /**
     * Creates the executor with its timings given, for tests.
     *
     * @param transport the device calls
     * @param states the assembler
     * @param locks the household's locks
     * @param refreshFavourites asks the favourites cache for one coalesced read
     * @param waiter how a regroup's verifying reads wait between polls
     * @param timing the longest a relative command waits for locks, and how long a regroup is verified for
     * @param ramp the ramp limits
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Runnable refreshFavourites, Waiter waiter, Timing timing, SonosRampSettings ramp) {
        this(transport, states, locks, refreshFavourites, waiter, timing, ramp, RelayHook.NONE);
    }

    /**
     * Creates the executor with the production timings, the ramp settings and the relay given.
     *
     * @param transport the speakers
     * @param states the assembler
     * @param locks the household's locks
     * @param refreshFavourites asks the favourites cache for one coalesced read
     * @param ramp the ramp limits
     * @param relay what a play asks of the relay
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Runnable refreshFavourites, SonosRampSettings ramp, RelayHook relay) {
        this(transport, states, locks, refreshFavourites, new ClockWaiter(), Timing.DEFAULT, ramp, relay);
    }

    /**
     * Creates the executor with everything given.
     *
     * @param transport the speakers
     * @param states the assembler
     * @param locks the household's locks
     * @param refreshFavourites asks the favourites cache for one coalesced read
     * @param waiter the waits between a regroup's reads
     * @param timing the waits and limits
     * @param ramp the ramp limits
     * @param relay what a play asks of the relay
     */
    public SonosExecutor(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                         Runnable refreshFavourites, Waiter waiter, Timing timing, SonosRampSettings ramp,
                         RelayHook relay) {
        this.relativeLockWait = timing.relativeLockWait();
        this.states = states;
        RampRunners ramps = new RampRunners(transport, states, locks, ramp);
        this.runners = new CommandRunners(transport, states, locks, ramps, new TopologyRunners(transport, states,
            locks, refreshFavourites, waiter, timing.verifyCap(), ramps.ramps(), relay));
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
        try {
            if (command.spec() instanceof RampPoint point) {
                return runners.point(pointRun(command, context, room.get(), point), point);
            }
            return runners.run(Run.of(command, context, room.get(), relativeLockWait), (SonosSpec) command.spec());
        } catch (HouseholdLocks.LockWaitException e) {
            return DeviceOutcomes.lockWait();
        }
    }

    /** A step waits for locks no longer than a relative command does; the end, which must land, waits for its own. */
    private Run pointRun(QueuedCommand command, ExecutionContext context, Catalogue.RoomEntry room, RampPoint point) {
        Deadline limit = point.kind() == RampPoint.Kind.STEP
            ? context.runDeadline().atMost(relativeLockWait) : context.runDeadline();
        return new Run(command, context, room, limit);
    }
}
