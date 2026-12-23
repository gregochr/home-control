package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;

/** The ways a {@link SonosRig} runs and waits for commands. */
abstract class RigCommands {

    /** The rig these run on. */
    private SonosRig rig() {
        return (SonosRig) this;
    }

    /** The resource of a numbered player's room. */
    public ResourceId room(int number) {
        return RigQueues.room(rig().states, number);
    }

    /** Runs a command through the executor on the calling thread, with a 30 s deadline on manual time. */
    public Outcome.Executed run(int number, CommandSpec spec) throws InterruptedException {
        return runAt(number, spec, rig().clock.instant());
    }

    /** Runs a command that was accepted at {@code enqueuedAt}. */
    public Outcome.Executed runAt(int number, CommandSpec spec, Instant enqueuedAt) throws InterruptedException {
        return RigQueues.run(rig(), room(number), spec, enqueuedAt, Duration.ofSeconds(30));
    }

    /** Runs a command through the executor on the calling thread, with the given run time. */
    public Outcome.Executed runUntil(int number, CommandSpec spec, Duration runTime) throws InterruptedException {
        return RigQueues.run(rig(), room(number), spec, rig().clock.instant(), runTime);
    }

    /** How many reports the ramp watch has judged: a test that sends a report waits on it, not on the clock. */
    public int judged() {
        return rig().wiring.judged();
    }

    /** Queues a command on a numbered player's room through the real queues and waits for its outcome. */
    public Outcome runQueued(int number, CommandSpec spec) throws Exception {
        return await(rig().queues.enqueue(room(number), spec, SonosRig.CLIENT)).outcome();
    }

    /** For a rig whose queues have no workers: queues the command so the platform knows it, then runs it here. */
    public Outcome.Executed runEnqueued(int number, CommandSpec spec) throws InterruptedException {
        return RigQueues.runEnqueued(rig(), number, spec);
    }

    /** Queues a group volume on a numbered player's room through the real queues and waits for its outcome. */
    public Outcome groupVolume(int number, int volume) throws Exception {
        return RigQueues.groupVolume(rig(), number, volume);
    }

    /** Waits for a queued command to be final. */
    public CommandStatus await(CommandId id) throws Exception {
        return RigQueues.await(rig().queues, id);
    }

    /** What a queued command's status says, or null while it is not final. */
    public Outcome outcomeOf(CommandId id) {
        return rig().queues.status(id).orElseThrow().outcome();
    }
}
