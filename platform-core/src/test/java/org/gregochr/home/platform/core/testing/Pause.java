package org.gregochr.home.platform.core.testing;

import java.util.concurrent.locks.LockSupport;

import org.gregochr.home.platform.core.time.Deadline;

/** Waits in real time for a fake that is meant to take a while, such as a silent network socket. */
public final class Pause {

    private Pause() {
    }

    /**
     * Parks the calling thread once, for the time left until the deadline, and returns at once if there is none. It
     * returns early, with the interrupt flag still set, if the thread is interrupted, and may return early for no
     * reason at all, as any park can: a caller that must wait the whole time, or that must react to an interrupt,
     * checks for them after it returns.
     *
     * @param deadline when to stop waiting
     */
    public static void until(Deadline deadline) {
        long nanos = deadline.remainingNanos();
        if (nanos > 0) {
            LockSupport.parkNanos(nanos);
        }
    }
}
