package org.gregochr.home.sonos.upnp.link;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * An executor run by hand on the calling thread. By default it runs a task as soon as it is given, but never one
 * inside another: a task given while one runs waits its turn. Held, it only keeps them, so a check can be left
 * running while other things happen.
 */
final class CheckExecutor implements Executor {

    private final Deque<Runnable> tasks = new ArrayDeque<>();
    private boolean held;
    private boolean draining;
    private boolean refusing;
    private Error failure;

    @Override
    public void execute(Runnable task) {
        if (refusing) {
            throw new RejectedExecutionException("refused");
        }
        if (failure != null) {
            throw failure;
        }
        tasks.add(task);
        if (!held) {
            drain();
        }
    }

    /** Keeps tasks from now on. */
    void hold() {
        held = true;
    }

    /** Refuses every task from now on, or not. */
    void refuse(boolean refuse) {
        refusing = refuse;
    }

    /** Throws this for every task from now on; null to stop. */
    void fail(Error error) {
        failure = error;
    }

    /** How many tasks are waiting. */
    int waiting() {
        return tasks.size();
    }

    /** Runs the oldest waiting task. */
    void runOne() {
        tasks.remove().run();
    }

    /** Runs tasks from now on, the waiting ones first. */
    void release() {
        held = false;
        drain();
    }

    private void drain() {
        if (draining) {
            return;
        }
        draining = true;
        try {
            while (!held && !tasks.isEmpty()) {
                tasks.remove().run();
            }
        } finally {
            draining = false;
        }
    }
}
