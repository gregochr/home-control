package org.gregochr.home.hue.state.model;

import org.gregochr.home.platform.core.time.ScheduledHandle;

/** One of the fake clock's timers. */
final class Timer implements ScheduledHandle {

    final Runnable task;
    final long due;
    boolean cancelled;
    private final HueRun run;

    Timer(HueRun run, Runnable task, long due) {
        this.run = run;
        this.task = task;
        this.due = due;
    }

    @Override
    public void cancel() {
        run.cancelling = this;
        run.hook("cancelling a timer");
        cancelled = true;
    }
}
