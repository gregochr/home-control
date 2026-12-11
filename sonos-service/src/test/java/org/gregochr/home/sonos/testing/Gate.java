package org.gregochr.home.sonos.testing;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;

/** A call that waits until the test lets it go. */
public final class Gate {

    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch released = new CountDownLatch(1);

    /**
     * Waits until a call is waiting at the gate.
     *
     * @throws InterruptedException if the test thread is interrupted
     */
    public void awaitEntered() throws InterruptedException {
        if (!entered.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("No call reached the gate");
        }
    }

    /** Lets the waiting call, and every later one, through. */
    public void release() {
        released.countDown();
    }

    /**
     * Called by a fake: says a call reached the gate, then waits until the test lets it go.
     *
     * @throws InterruptedException if the waiting thread is interrupted
     */
    void pass() throws InterruptedException {
        entered.countDown();
        if (!released.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("A held call was never released");
        }
    }
}
