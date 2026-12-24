package org.gregochr.home.sonos.relay;

import java.net.InetAddress;

import org.gregochr.home.platform.core.time.Deadline;

/** Who may connect to the relay. */
@FunctionalInterface
public interface Admission {

    /**
     * Whether an address may connect now. It never blocks.
     *
     * @param address where the connection is from
     * @return true if it may
     */
    boolean now(InetAddress address);

    /**
     * Waits for an address that may not connect now to be allowed to. By default nothing changes, so nothing is waited
     * for.
     *
     * @param address where the connection is from
     * @param deadline when to give up
     * @return true if it may connect after all
     * @throws InterruptedException if interrupted while waiting
     */
    default boolean soon(InetAddress address, Deadline deadline) throws InterruptedException {
        return false;
    }
}
