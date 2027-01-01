package org.gregochr.home.hue.state.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * Work that the service runs beside the stream loop (a probe, a reconciliation), made to move only when the harness
 * says: it has a thread of its own that stands at each of its requests, and only one of the two threads runs at a
 * time, so a run stays what its seed says.
 */
final class Side {

    static final ThreadLocal<Side> ON = new ThreadLocal<>();

    final String name;
    /** Whether whatever it finds different forces a reconnect, as a topology read's differences do. */
    boolean forces;
    private final Semaphore go = new Semaphore(0);
    private final Semaphore stood = new Semaphore(0);
    private final Thread thread;
    private boolean done;
    private Throwable failure;

    Side(String name, Runnable work) {
        this.name = name;
        this.thread = Thread.ofVirtual().name(name).start(() -> {
            await(go);
            ON.set(this);
            try {
                work.run();
            } catch (RuntimeException | Error e) {
                failure = e;
            } finally {
                done = true;
                stood.release();
            }
        });
    }

    boolean correcting() {
        return forces;
    }

    /** Lets it go on to where it next stands, or to its end. Returns whether it has ended. */
    boolean resume() {
        go.release();
        await(stood);
        if (!done) {
            return false;
        }
        try {
            assertThat(thread.join(TestPatience.PATIENCE)).as("%s ended", name).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        if (failure != null) {
            throw new AssertionError(name + " failed", failure);
        }
        return true;
    }

    /** Called on the side's own thread: waits here to be let on. */
    void stand() {
        stood.release();
        await(go);
    }

    private static void await(Semaphore semaphore) {
        try {
            assertThat(semaphore.tryAcquire(TestPatience.PATIENCE.toMillis(), TimeUnit.MILLISECONDS))
                .as("the other thread handed over").isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
