package org.gregochr.home.sonos.relay;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * A point where a thread stays put until the test releases it: neither an interrupt nor the closing of a stream ends
 * the wait, which a gate of {@link ScriptedUpstream} does.
 */
final class Stuck implements AutoCloseable {

    private final CountDownLatch reached = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);

    /** Waits here, whatever interrupts it, and keeps the interrupt. */
    void here() {
        reached.countDown();
        boolean interrupted = false;
        Deadline patience = Deadline.after(Ticker.system(), TestPatience.SOCKET);
        while (released.getCount() > 0 && !patience.hasPassed()) {
            try {
                if (released.await(patience.remainingNanos(), TimeUnit.NANOSECONDS)) {
                    break;
                }
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    void awaitReached() {
        try {
            if (!reached.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("Nothing came to be stuck");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        released.countDown();
    }
}
