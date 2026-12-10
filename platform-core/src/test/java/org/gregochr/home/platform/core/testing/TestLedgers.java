package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Sweep;

/**
 * A {@link CommandLedger} over a service's queues, for the tests of other modules, which cannot reach the
 * package-private adapter that the queues give their own commands. It delegates to the queues' public methods, so a
 * test can run an executor straight through, with a context that carries it, against real queues or a mock.
 */
public final class TestLedgers {

    private TestLedgers() {
    }

    /**
     * Returns the ledger over the queues.
     *
     * @param queues the queues, which may be a real instance or a mock
     * @return the ledger
     * @throws NullPointerException if the queues are null
     */
    public static CommandLedger over(CommandQueues queues) {
        return new OverQueues(Objects.requireNonNull(queues, "queues"));
    }

    private record OverQueues(CommandQueues queues) implements CommandLedger {

        @Override
        public void recordApplied(ResourceId resource, CommandFamily family, CommandId by) {
            queues.recordApplied(resource, family, by);
        }

        @Override
        public boolean newerApplied(ResourceId resource, CommandFamily family, CommandId command) {
            return queues.newerApplied(resource, family, command);
        }

        @Override
        public void clearSettling(ResourceId resource) {
            queues.clearSettling(resource);
        }

        @Override
        public Sweep supersedeQueued(ResourceId resource, CommandFamily family, CommandId into) {
            return queues.supersedeQueued(resource, family, into);
        }

        @Override
        public Optional<CommandId> runningBefore(ResourceId resource, CommandFamily family, CommandId into) {
            return queues.runningBefore(resource, family, into);
        }

        @Override
        public CompletableFuture<CommandStatus> await(CommandId id, Duration patience) {
            return queues.outcomes().await(id, patience);
        }
    }
}
