package org.gregochr.home.music.config;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;

/**
 * The service takes no commands: it plays nothing and there is no write API (docs/STEP-12B.md section 4). The starter
 * still wants an executor and a projection, and these refuse everything, so a command that someone added without
 * them would fail at once. An ArchUnit rule keeps the queues out of everything but {@code config}.
 */
final class NoCommands implements CommandExecutor, FamilyProjection {

    private static final String REFUSED = "The music service takes no commands";

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) {
        throw new UnsupportedOperationException(REFUSED);
    }

    @Override
    public Object reported(Object reportedState, CommandFamily family) {
        throw new UnsupportedOperationException(REFUSED);
    }

    @Override
    public boolean settledBy(CommandFamily family, Object settling, Object reported) {
        throw new UnsupportedOperationException(REFUSED);
    }
}
