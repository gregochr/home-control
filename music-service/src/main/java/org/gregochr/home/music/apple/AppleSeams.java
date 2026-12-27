package org.gregochr.home.music.apple;

import java.util.concurrent.Executor;

import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * What a test replaces, so that none calls Apple or depends on a thread's timing.
 *
 * @param transport sends the calls
 * @param worker runs a lookup of names
 * @param waiter waits for a turn
 */
public record AppleSeams(AppleTransport transport, Executor worker, Waiter waiter) {

    /**
     * The real ones.
     *
     * @return the JDK's client, a virtual thread for each lookup and real waits
     */
    public static AppleSeams real() {
        return new AppleSeams(new HttpAppleTransport(),
            task -> Thread.ofVirtual().name("apple-names").start(task), new ClockWaiter());
    }
}
