package org.gregochr.home.platform.core.command;

import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Runs an executor so that nothing it does can escape: the MDC carries the client, command and resource for the
 * duration, and anything thrown becomes a {@code Failed(internal)} outcome whose detail leaks nothing.
 */
final class GuardedExecution {

    static final String MDC_CLIENT = "client";
    static final String MDC_COMMAND = "command";
    static final String MDC_RESOURCE = "resource";

    private static final Logger LOG = LoggerFactory.getLogger(GuardedExecution.class);

    private GuardedExecution() {
    }

    static Outcome.Executed run(CommandExecutor executor, QueuedCommand command, ExecutionContext context) {
        MDC.put(MDC_CLIENT, command.clientId());
        MDC.put(MDC_COMMAND, command.spec().name());
        MDC.put(MDC_RESOURCE, command.resource().identity());
        try {
            return Objects.requireNonNull(executor.execute(command, context), "executor result");
        } catch (Throwable t) {
            if (t instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOG.error("Command {} ({}) failed unexpectedly", command.id(), command.spec().name(), t);
            return new Outcome.Failed(Problems.internal());
        } finally {
            MDC.remove(MDC_CLIENT);
            MDC.remove(MDC_COMMAND);
            MDC.remove(MDC_RESOURCE);
        }
    }
}
