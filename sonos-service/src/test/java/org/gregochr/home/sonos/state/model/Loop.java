package org.gregochr.home.sonos.state.model;

import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * The service's executor and scheduler with no thread: a task handed to the executor waits until the run draws it,
 * in any order; a timer fires when the clock is advanced over it, and what it hands to the executor waits again.
 * That wait is "a timer task that has started and not yet taken the lock".
 */
final class Loop implements Executor, Scheduler {

    private static final class Timer implements ScheduledHandle {
        private final Runnable task;
        private final Duration period;
        private final long order;
        private Instant due;
        private boolean cancelled;

        private Timer(Runnable task, Instant due, Duration period, long order) {
            this.task = task;
            this.due = due;
            this.period = period;
            this.order = order;
        }

        @Override
        public void cancel() {
            cancelled = true;
        }
    }

    static final Duration PAST_A_LEASE = Duration.ofSeconds(1900);

    final ManualClock clock = new ManualClock();
    /** The wall clock the service reads, which may be put forward while the monotonic one is not. */
    final Wall wall = new Wall();
    private final List<Runnable> ready = new ArrayList<>();
    private final List<Timer> timers = new ArrayList<>();
    private long order;
    /** A dead service's tasks are dropped: the process is gone. */
    boolean dead;

    @Override
    public void execute(Runnable task) {
        if (dead) {
            return;
        }
        if (joined(task)) {
            task.run();
        } else {
            ready.add(task);
        }
    }

    /** The probe waits for its checks, and a check for its three calls: with one thread those must run at once. */
    private static boolean joined(Runnable task) {
        String name = task.getClass().getName();
        return name.contains("AsyncSupply") || name.contains("SpeakerChecks$$")
            && StackWalker.getInstance().walk(frames -> frames.anyMatch(f -> f.getMethodName().equals("probeAll")));
    }

    /** Told after each task: a read's answers are in once the task that asked for it has ended. */
    Runnable taskEnded = () -> { };

    int ready() {
        return ready.size();
    }

    /** Whether work is queued, or a timer has fallen due while a slow call held the host: neither has run yet. */
    boolean workStillToRun() {
        return !ready.isEmpty() || timers.stream()
            .anyMatch(timer -> !timer.cancelled && timer.period == null && !timer.due.isAfter(clock.instant()));
    }

    /** Checks of speakers now on the stack: the probe would wait for ever for one of them. */
    private int checking;

    /**
     * Runs the task the number picks. The link's periodic work waits for the checks it starts or finds running, which
     * on one thread means that those still queued run first, and that it cannot fall inside one.
     */
    void run(int pick) {
        if (ready.isEmpty()) {
            return;
        }
        int at = Math.floorMod(pick, ready.size());
        if (name(ready.get(at)).contains("SonosLink$$")) {
            if (checking > 0) {
                return;
            }
            Runnable tick = ready.remove(at);
            for (int i = 0; i < ready.size(); i++) {
                if (name(ready.get(i)).contains("SpeakerChecks$$")) {
                    check(ready.remove(i));
                    i = -1;
                }
            }
            tick.run();
            taskEnded.run();
            return;
        } else if (name(ready.get(at)).contains("SpeakerChecks$$")) {
            check(ready.remove(at));
        } else {
            ready.remove(at).run();
        }
        taskEnded.run();
    }

    /** Runs a task that does not tell the listeners, if one is ready: what they are owed waits and gathers. */
    boolean runAheadOfTheListeners() {
        for (int i = 0; i < ready.size(); i++) {
            if (!name(ready.get(i)).contains("SerialExecutor")) {
                run(i);
                return true;
            }
        }
        return false;
    }

    private static String name(Runnable task) {
        return task.getClass().getName();
    }

    private void check(Runnable task) {
        checking++;
        try {
            task.run();
        } finally {
            checking--;
        }
    }

    long nanos() {
        return Duration.between(ManualClock.DEFAULT_START, clock.instant()).toNanos();
    }

    @Override
    public ScheduledHandle schedule(Runnable task, Duration delay) {
        Timer timer = new Timer(task, clock.instant().plus(delay), null, order++);
        timers.add(timer);
        return timer;
    }

    @Override
    public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
        Timer timer = new Timer(task, clock.instant().plus(initialDelay), period, order++);
        timers.add(timer);
        return timer;
    }

    final class Wall extends Clock {
        private Duration ahead = Duration.ZERO;

        void step(Duration amount) {
            ahead = ahead.plus(amount);
        }

        /** Puts the last step back, if there is one; true where there was. */
        boolean back() {
            if (ahead.isZero()) {
                return false;
            }
            ahead = ahead.minus(PAST_A_LEASE);
            return true;
        }

        @Override
        public Instant instant() {
            return clock.instant().plus(ahead);
        }

        @Override
        public ZoneId getZone() {
            return clock.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** The host sleeps: both clocks go on and nothing runs; what fell due runs late, at the next advance. */
    void suspend(Duration amount) {
        clock.advance(amount);
    }

    /** Moves the clock, firing what falls due, in time order. What the timers hand on is left waiting. */
    void advance(Duration amount) {
        Instant target = clock.instant().plus(amount);
        for (Timer next = firstDue(target); next != null; next = firstDue(target)) {
            if (next.due.isAfter(clock.instant())) {
                clock.advance(Duration.between(clock.instant(), next.due));
            }
            if (next.period == null) {
                timers.remove(next);
            } else {
                next.due = next.due.plus(next.period);
                // after a sleep the periods slept through are not all made up
                if (next.due.isBefore(clock.instant())) {
                    next.due = clock.instant().plus(next.period);
                }
            }
            if (!dead) {
                next.task.run();
                taskEnded.run();
            }
        }
        if (target.isAfter(clock.instant())) {
            clock.advance(Duration.between(clock.instant(), target));
        }
    }

    /** The timer due first by then, or null if none is; cancelled ones are forgotten on the way. */
    private Timer firstDue(Instant target) {
        Timer next = null;
        for (int i = timers.size() - 1; i >= 0; i--) {
            Timer timer = timers.get(i);
            if (timer.cancelled) {
                timers.remove(i);
            } else if (!timer.due.isAfter(target) && (next == null || timer.due.isBefore(next.due)
                    || timer.due.equals(next.due) && timer.order < next.order)) {
                next = timer;
            }
        }
        return next;
    }

    /** How long until the next timer falls due, or null if none is set. */
    Duration untilNext() {
        Instant next = null;
        for (Timer timer : timers) {
            if (!timer.cancelled && (next == null || timer.due.isBefore(next))) {
                next = timer.due;
            }
        }
        return next == null ? null : Duration.between(clock.instant(), next);
    }

    /** The process ends: nothing of it runs again. */
    void kill() {
        dead = true;
        ready.clear();
        timers.clear();
    }

    /** The next process, on the same clock. */
    void revive() {
        dead = false;
    }
}
