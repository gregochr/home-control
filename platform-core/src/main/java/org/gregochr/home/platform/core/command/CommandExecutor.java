package org.gregochr.home.platform.core.command;

/**
 * Runs a command against a device. A service supplies one. The platform promises one command at a time per
 * resource, in order, and nothing more: device locks (Sonos topology and coordinator locks, the Hue limiter) belong
 * to the executor.
 *
 * <p>Anything an executor throws becomes a {@code Failed} outcome with problem {@code internal}.
 */
@FunctionalInterface
public interface CommandExecutor {

    /**
     * Executes one command, blocking until it is done.
     *
     * @param command the command
     * @param context the frozen state, target and deadline
     * @return {@code Succeeded} or {@code Failed}
     * @throws InterruptedException if interrupted while waiting
     */
    Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException;
}
