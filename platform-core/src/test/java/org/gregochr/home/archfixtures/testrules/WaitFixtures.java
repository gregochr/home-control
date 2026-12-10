package org.gregochr.home.archfixtures.testrules;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/**
 * Classes that wait in real time, or do not, outside the analysed packages; the tests of {@code TestRules} run each
 * rule against them to show it can fail.
 */
public final class WaitFixtures {

    private WaitFixtures() {
    }

    /** Something that sleeps for a number of milliseconds. */
    public interface Sleeper {
        /**
         * Sleeps.
         *
         * @param millis how long
         * @throws InterruptedException if interrupted
         */
        void sleep(long millis) throws InterruptedException;
    }

    /** Sleeps through a reference to {@code Thread.sleep}, which a call-only rule would miss. */
    public static class SleepsByReference {
        /** The reference. */
        public final Sleeper sleeper = Thread::sleep;
    }

    /** Sleeps through a call of {@code TimeUnit.sleep}. */
    public static class SleepsByUnit {
        /**
         * Sleeps.
         *
         * @throws InterruptedException if interrupted
         */
        public void rest() throws InterruptedException {
            TimeUnit.MILLISECONDS.sleep(1);
        }
    }

    /** Sleeps through a reference to {@code TimeUnit.sleep}. */
    public static class SleepsByUnitReference {
        /** The reference. */
        public final Sleeper sleeper = TimeUnit.MILLISECONDS::sleep;
    }

    /** Parks the thread for a time. */
    public static class ParksForNanos {
        /** Parks. */
        public void rest() {
            LockSupport.parkNanos(1L);
        }
    }

    /** Parks the thread until a time. */
    public static class ParksUntil {
        /** Parks. */
        public void rest() {
            LockSupport.parkUntil(1L);
        }
    }

    /** Parks the thread through a reference, which a call-only rule would miss. */
    public static class ParksByReference {
        /** The reference. */
        public final Runnable parker = LockSupport::park;
    }

    /** Waits for a latch, which is how tests wait. */
    public static class Awaits {
        /**
         * Waits.
         *
         * @throws InterruptedException if interrupted
         */
        public void rest() throws InterruptedException {
            new CountDownLatch(0).await(1, TimeUnit.MILLISECONDS);
        }
    }
}
