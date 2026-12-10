package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

/** A thread that will not be stopped, for the tests that show a close or a shutdown copes with one. */
public final class Stubborn {

    private static final long SLICE_NANOS = Duration.ofMillis(5).toNanos();

    private Stubborn() {
    }

    /**
     * Blocks the calling thread until the release is given, and ignores every interrupt meanwhile, as a thread stuck
     * in code that swallows them does. It takes the interrupt flag with {@link Thread#interrupted()} each time round
     * (a parked thread whose flag is set would otherwise return at once and spin), parks in short slices so the
     * release is seen promptly, and sets the flag again when it returns, so the thread's owner still learns it was
     * interrupted.
     *
     * @param released says when to stop; read from the calling thread, so it must be thread-safe
     */
    public static void spinUntil(BooleanSupplier released) {
        boolean interrupted = false;
        while (!released.getAsBoolean()) {
            interrupted |= Thread.interrupted();
            LockSupport.parkNanos(SLICE_NANOS);
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
