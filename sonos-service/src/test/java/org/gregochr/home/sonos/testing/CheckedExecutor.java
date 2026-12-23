package org.gregochr.home.sonos.testing;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.command.HouseholdLocks;

/**
 * Runs commands on the queue workers and writes down every time a worker finishes one still holding a lock. It can
 * also hold one command after its worker has taken it and before it does anything: that command is its queue's
 * running command and holds no lock yet, the moment a sweep reports as {@code runningBefore}.
 */
public final class CheckedExecutor implements CommandExecutor {

    /** A command parked until the test lets it go. */
    public static final class Parked {

        private final String path;
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        private Parked(String path) {
            this.path = path;
        }

        /** Waits until the command is parked. */
        public void awaitEntered() throws InterruptedException {
            if (!entered.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("No command was parked on " + path);
            }
        }

        /** Lets the parked command go on. */
        public void release() {
            released.countDown();
        }
    }

    private final CommandExecutor delegate;
    private final HouseholdLocks locks;
    private final List<String> violations = new CopyOnWriteArrayList<>();
    private volatile Parked parked;
    private final Map<String, Parked> after = new ConcurrentHashMap<>();

    CheckedExecutor(CommandExecutor delegate, HouseholdLocks locks) {
        this.delegate = delegate;
        this.locks = locks;
    }

    /** Each command a worker finished while still holding a lock. */
    public List<String> violations() {
        return List.copyOf(violations);
    }

    /** Parks the next command run on a room's queue, whatever it is, until the returned handle is released. */
    public Parked parkNextOn(String resourcePath) {
        Parked next = new Parked(resourcePath);
        parked = next;
        return next;
    }

    /**
     * Parks the next command run on a room's queue after its executor has answered and before the queue has taken
     * the answer, until the returned handle is released: for a ramp command, after its starter ran and before it
     * installs. Several rooms may be parked at once.
     */
    public Parked parkAfterNextOn(String resourcePath) {
        Parked next = new Parked(resourcePath);
        after.put(resourcePath, next);
        return next;
    }

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException {
        if (command.spec() instanceof Marker) {
            return new Outcome.Succeeded(true, null);
        }
        park(command);
        try {
            Outcome.Executed result = delegate.execute(command, context);
            parkAfter(command);
            return result;
        } finally {
            if (!locks.holdsNothing()) {
                violations.add(command.spec().name() + " on " + command.resource().path());
            }
        }
    }

    private void parkAfter(QueuedCommand command) throws InterruptedException {
        Parked current = after.remove(command.resource().path());
        if (current != null) {
            current.entered.countDown();
            if (!current.released.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("A parked command was never released");
            }
        }
    }

    private void park(QueuedCommand command) throws InterruptedException {
        Parked current = parked;
        if (current != null && current.path.equals(command.resource().path())) {
            parked = null;
            current.entered.countDown();
            if (!current.released.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("A parked command was never released");
            }
        }
    }
}
