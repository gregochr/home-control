package org.gregochr.home.platform.core.time;

/** A handle on a scheduled task, so its owner can cancel it. */
@FunctionalInterface
public interface ScheduledHandle {

    /** Cancels the task. A task already running finishes; a repeating task does not run again. */
    void cancel();
}
