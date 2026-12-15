package org.gregochr.home.sonos.testing;

import java.time.Duration;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.Outcome;

/** Runs a command on a rig's room through an executor other than the rig's own, such as one the beans build. */
public final class ExecutorRuns {

    private ExecutorRuns() {
    }

    /**
     * Runs the command on the calling thread with a 30 s deadline on the rig's manual time.
     *
     * @param rig the rig whose room, clock and ledger are used
     * @param executor the executor that runs it
     * @param number the numbered player whose room it is for
     * @param spec the command
     * @return what it came to
     * @throws InterruptedException if the thread is interrupted
     */
    public static Outcome.Executed run(SonosRig rig, CommandExecutor executor, int number, CommandSpec spec)
        throws InterruptedException {
        return RigQueues.run(rig, executor, rig.room(number), spec, rig.clock.instant(), Duration.ofSeconds(30));
    }
}
