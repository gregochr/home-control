package org.gregochr.home.platform.web.fixture;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A lamp executor the tests script. By default every command succeeds at once. A test can make the next commands
 * wait on a {@link Hold}, fail, or ignore interruption the way a stuck device call does.
 */
public final class FakeLampExecutor implements CommandExecutor {

    /** What the executor does with a command. */
    @FunctionalInterface
    public interface Behaviour {

        /**
         * Runs a command.
         *
         * @param command the command
         * @return how it ended
         * @throws InterruptedException if interrupted while waiting
         */
        Outcome.Executed run(QueuedCommand command) throws InterruptedException;
    }

    /** A gate that holds commands until a test releases it. */
    public static final class Hold {
        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private final boolean ignoreInterrupts;
        private final Outcome.Executed result;

        Hold(boolean ignoreInterrupts, Outcome.Executed result) {
            this.ignoreInterrupts = ignoreInterrupts;
            this.result = result;
        }

        /**
         * Waits until a command has reached the gate.
         *
         * @return true if one did within the network patience
         * @throws InterruptedException if the test thread is interrupted
         */
        public boolean awaitStarted() throws InterruptedException {
            return started.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        }

        /** Lets the held commands finish. */
        public void release() {
            released.countDown();
        }

        Outcome.Executed pass() throws InterruptedException {
            started.countDown();
            if (!ignoreInterrupts) {
                released.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                return result;
            }
            boolean interrupted = false;
            while (released.getCount() > 0) {
                try {
                    released.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
            return result;
        }
    }

    private final AtomicReference<Behaviour> behaviour = new AtomicReference<>(
        command -> new Outcome.Succeeded(false, null));
    private final List<String> executed = new CopyOnWriteArrayList<>();

    /**
     * Makes every later command wait at a gate, then succeed.
     *
     * @return the gate
     */
    public Hold hold() {
        return hold(new Outcome.Succeeded(false, null));
    }

    /**
     * Makes every later command wait at a gate, then end as given.
     *
     * @param result the outcome after release
     * @return the gate
     */
    public Hold hold(Outcome.Executed result) {
        Hold hold = new Hold(false, result);
        behaviour.set(command -> hold.pass());
        return hold;
    }

    /**
     * Makes every later command wait at a gate that interruption can't open, as a stuck device call would.
     *
     * @return the gate
     */
    public Hold holdIgnoringInterrupts() {
        Hold hold = new Hold(true, new Outcome.Succeeded(false, null));
        behaviour.set(command -> hold.pass());
        return hold;
    }

    /**
     * Sets what every later command does.
     *
     * @param next the behaviour
     */
    public void behave(Behaviour next) {
        behaviour.set(next);
    }

    /** Goes back to succeeding at once. */
    public void reset() {
        behaviour.set(command -> new Outcome.Succeeded(false, null));
        executed.clear();
    }

    /**
     * Returns the names of the commands that started, in order.
     *
     * @return the names
     */
    public List<String> executed() {
        return List.copyOf(executed);
    }

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException {
        executed.add(command.spec().name());
        return behaviour.get().run(command);
    }
}
