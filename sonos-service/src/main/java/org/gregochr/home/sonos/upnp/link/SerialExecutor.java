package org.gregochr.home.sonos.upnp.link;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs tasks one at a time, in the order they were given, on the threads of a backing executor (the link's virtual
 * threads). {@link #execute} only queues, so whoever calls it is never held up by the work. A task that throws is
 * logged by class and the next one still runs.
 *
 * <p>One thing runs ahead of the queue: what {@link #first} was given, before the next task, however many times it was
 * asked for. It takes no room, so it is never dropped and can never fill the queue it speaks of.
 *
 * <p>The queue is bounded. When it is full the new task is dropped, a warning is logged once for the episode (until
 * the queue has drained), and the overflow action runs so the owner can resynchronise whoever missed it.
 */
final class SerialExecutor implements Executor {

    private static final Logger LOG = LoggerFactory.getLogger(SerialExecutor.class);

    private final Executor backing;
    private final int capacity;
    private final Runnable overflow;
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private boolean running;
    private boolean overflowing;
    /** What to run before the next task, or null. */
    private Runnable ahead;

    SerialExecutor(Executor backing, int capacity, Runnable overflow) {
        this.backing = backing;
        this.capacity = capacity;
        this.overflow = overflow;
    }

    @Override
    public void execute(Runnable task) {
        boolean dropped;
        boolean first = false;
        boolean start = false;
        synchronized (this) {
            dropped = tasks.size() >= capacity;
            if (dropped) {
                first = !overflowing;
                overflowing = true;
            } else {
                tasks.add(task);
                start = !running;
                running = true;
            }
        }
        if (dropped) {
            if (first) {
                LOG.warn("A link task queue is full ({} waiting); tasks are dropped and state is resynchronised",
                    capacity);
            }
            overflow.run();
        } else if (start) {
            backing.execute(this::drain);
        }
    }

    /** Runs this before the next task in the queue, waking the executor if it is idle. */
    void first(Runnable task) {
        boolean start;
        synchronized (this) {
            ahead = task;
            start = !running;
            running = true;
        }
        if (start) {
            backing.execute(this::drain);
        }
    }

    private void drain() {
        while (true) {
            Runnable next;
            synchronized (this) {
                next = ahead != null ? ahead : tasks.poll();
                ahead = null;
                if (next == null) {
                    running = false;
                    overflowing = false;
                    return;
                }
            }
            try {
                next.run();
            } catch (RuntimeException e) {
                LOG.warn("A queued link task failed: {}", e.getClass().getSimpleName());
            }
        }
    }
}
