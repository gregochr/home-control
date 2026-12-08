package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * A {@link Scheduler} driven by hand. It owns a {@link ManualClock}: {@link #advance(Duration)} moves that clock
 * and runs every task that falls due, in time order (ties in scheduling order), including tasks scheduled by the
 * tasks it runs. While a task runs, the clock reads the task's due time. It is thread-safe; tasks run on the
 * thread that calls {@code advance}.
 */
public final class ManualScheduler implements Scheduler {

    private final ManualClock clock;
    private final PriorityQueue<Task> tasks = new PriorityQueue<>(
        Comparator.comparing((Task task) -> task.due).thenComparingLong(task -> task.order));
    private final List<Throwable> failures = new CopyOnWriteArrayList<>();
    private long nextOrder;

    /** Creates a scheduler with a clock at {@link ManualClock#DEFAULT_START}. */
    public ManualScheduler() {
        this(new ManualClock());
    }

    /**
     * Creates a scheduler over a clock.
     *
     * @param clock the clock this scheduler moves
     */
    public ManualScheduler(ManualClock clock) {
        this.clock = clock;
    }

    /**
     * Returns the clock this scheduler moves.
     *
     * @return the clock
     */
    public ManualClock clock() {
        return clock;
    }

    @Override
    public synchronized ScheduledHandle schedule(Runnable task, Duration delay) {
        return add(new Task(task, clock.instant().plus(delay), null));
    }

    @Override
    public synchronized ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay,
            Duration period) {
        return add(new Task(task, clock.instant().plus(initialDelay), period));
    }

    private ScheduledHandle add(Task task) {
        task.order = nextOrder++;
        tasks.add(task);
        return task;
    }

    /**
     * Returns what tasks have thrown. Like {@code ExecutorScheduler}, {@code advance} swallows a throwing task, so
     * later runs and other tasks are not affected; tests can look at the failures here.
     *
     * @return the throwables, oldest first
     */
    public List<Throwable> failures() {
        return List.copyOf(failures);
    }

    /**
     * Returns how many tasks are waiting to run.
     *
     * @return the number of tasks not cancelled and not finished
     */
    public synchronized int pendingTasks() {
        return (int) tasks.stream().filter(task -> !task.cancelled).count();
    }

    /**
     * Moves the clock forward and runs every task that falls due on the way, in time order.
     *
     * @param amount how far to move
     */
    public void advance(Duration amount) {
        Instant target = target(amount);
        Runnable next = takeDue(target);
        while (next != null) {
            try {
                next.run();
            } catch (Throwable t) {
                failures.add(t);
            }
            next = takeDue(target);
        }
    }

    /** The target is read under the same lock the tasks are taken under, so it can't be stale. */
    private synchronized Instant target(Duration amount) {
        return clock.instant().plus(amount);
    }

    /**
     * Takes the next task due by the target, or, when there is none, moves the clock to the target. Both happen in
     * one hold of the lock, so a task scheduled by another thread during the advance is either taken here (if it is
     * due by the target) or scheduled afterwards, relative to the clock already at the target; it can never be left
     * behind the clock.
     */
    private synchronized Runnable takeDue(Instant target) {
        while (!tasks.isEmpty() && tasks.peek().cancelled) {
            tasks.poll();
        }
        Task head = tasks.peek();
        if (head == null || head.due.isAfter(target)) {
            if (clock.instant().isBefore(target)) {
                clock.advance(Duration.between(clock.instant(), target));
            }
            return null;
        }
        tasks.poll();
        if (head.due.isAfter(clock.instant())) {
            clock.advance(Duration.between(clock.instant(), head.due));
        }
        if (head.period != null) {
            head.due = head.due.plus(head.period);
            head.order = nextOrder++;
            tasks.add(head);
        }
        return head.task;
    }

    private static final class Task implements ScheduledHandle {
        private final Runnable task;
        private final Duration period;
        private Instant due;
        private long order;
        private volatile boolean cancelled;

        Task(Runnable task, Instant due, Duration period) {
            this.task = task;
            this.due = due;
            this.period = period;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }
    }
}
