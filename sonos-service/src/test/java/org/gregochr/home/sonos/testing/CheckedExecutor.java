package org.gregochr.home.sonos.testing;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.sonos.command.HouseholdLocks;

/** Runs commands on the queue workers and writes down every time a worker finishes one still holding a lock. */
public final class CheckedExecutor implements CommandExecutor {

    private final CommandExecutor delegate;
    private final HouseholdLocks locks;
    private final List<String> violations = new CopyOnWriteArrayList<>();

    CheckedExecutor(CommandExecutor delegate, HouseholdLocks locks) {
        this.delegate = delegate;
        this.locks = locks;
    }

    /** Each command a worker finished while still holding a lock. */
    public List<String> violations() {
        return List.copyOf(violations);
    }

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException {
        try {
            return delegate.execute(command, context);
        } finally {
            if (!locks.holdsNothing()) {
                violations.add(command.spec().name() + " on " + command.resource().path());
            }
        }
    }
}
