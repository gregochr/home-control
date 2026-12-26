package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.ReportedOnlineAvailability;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.room.SonosFamilyProjection;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;

/** What a {@link SonosRig} needs to build the real queues and to run one command straight through the executor. */
final class RigQueues {

    private RigQueues() {
    }

    /** The platform's real queues, with workers on virtual threads once started. */
    static CommandQueues of(StateStore store, ManualClock clock, LongSupplier ticker, ManualScheduler scheduler,
            CommandExecutor executor) {
        return new CommandQueues(dependencies(store, clock, ticker, scheduler, executor));
    }

    /** The state store of a rig, on its manual clock and time. */
    static StateStore store(ManualClock clock, LongSupplier ticker, ManualScheduler scheduler) {
        return new StateStore(SonosKinds.SERVICE, clock, ticker, scheduler, UUID.randomUUID());
    }

    /** The resource of a numbered player's room. */
    static ResourceId room(RoomStates states, int number) {
        return SonosKinds.room(states.catalogue().roomOf(FakeIds.player(number)).orElseThrow().key());
    }

    /** What the queues, and a ramp runner on them, are built from. */
    static QueueDependencies dependencies(StateStore store, ManualClock clock, LongSupplier ticker,
            ManualScheduler scheduler, CommandExecutor executor) {
        return new QueueDependencies(store, clock, scheduler, executor, new SonosFamilyProjection(),
            new ReportedOnlineAvailability(), new LivenessRegistry(), Thread.ofVirtual().factory(), UUID::randomUUID,
            ticker);
    }

    /** Runs a command accepted at {@code enqueuedAt} on the calling thread, with the given run time. */
    static Outcome.Executed run(SonosRig rig, ResourceId resource, CommandSpec spec, Instant enqueuedAt,
            Duration runTime) throws InterruptedException {
        return run(rig, rig.executor, resource, spec, enqueuedAt, runTime);
    }

    /** As above, through the given executor instead of the rig's own. */
    static Outcome.Executed run(SonosRig rig, CommandExecutor executor, ResourceId resource, CommandSpec spec,
            Instant enqueuedAt, Duration runTime) throws InterruptedException {
        QueuedCommand command = new QueuedCommand(spec, new CommandId(UUID.randomUUID()), resource, enqueuedAt,
            SonosRig.CLIENT, 0L, rig.time.ticker().getAsLong());
        return executor.execute(command, ExecutionContext.of(null, null, resource, rig.clock, rig.time.ticker(),
            runTime, rig.queues.ledger()));
    }

    /** Queues a command, which a rig with no workers leaves alone, then runs it here under its own id. */
    static Outcome.Executed runEnqueued(SonosRig rig, int number, CommandSpec spec) throws InterruptedException {
        ResourceId resource = rig.room(number);
        CommandId id = rig.queues.enqueue(resource, spec, SonosRig.CLIENT);
        QueuedCommand command = new QueuedCommand(spec, id, resource, rig.clock.instant(), SonosRig.CLIENT, 0L,
            rig.time.ticker().getAsLong());
        return rig.executor.execute(command, ExecutionContext.of(null, null, resource, rig.clock,
            rig.time.ticker(), Duration.ofSeconds(30), rig.queues.ledger()));
    }

    /** Waits for a queued command to be final. */
    static CommandStatus await(CommandQueues queues, CommandId id) throws Exception {
        return queues.outcomes().await(id, Duration.ofMinutes(5)).get(TestPatience.SECONDS, TimeUnit.SECONDS);
    }

    /** Queues a group volume on a numbered player's room through the real queues and waits for its outcome. */
    static Outcome groupVolume(SonosRig rig, int number, int volume) throws Exception {
        String key = rig.states.catalogue().roomOf(FakeIds.player(number)).orElseThrow().key().value();
        return await(rig.queues, rig.commands.groupVolume(key, Bodies.value(volume), SonosRig.CLIENT)).outcome();
    }
}
