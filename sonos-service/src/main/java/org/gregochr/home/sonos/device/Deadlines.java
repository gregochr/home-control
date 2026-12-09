package org.gregochr.home.sonos.device;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * The deadlines of the device calls of one compound sequence (a favourite's browse pages, queue calls, seek and play).
 * Each call asks for its own, just before it is made, so a slow call does not eat the next one's time. Every deadline
 * is on the monotonic ticker, so a step of the wall clock cannot move one.
 */
@FunctionalInterface
public interface Deadlines {

    /**
     * The deadline of the next device call, worked out now.
     *
     * @return when that call must be over
     */
    Deadline next();

    /**
     * The same deadline for every call.
     *
     * @param deadline the deadline
     * @return deadlines that always give it
     */
    static Deadlines fixed(Deadline deadline) {
        return () -> deadline;
    }
}
