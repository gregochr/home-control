package org.gregochr.home.sonos.device;

import java.util.concurrent.ThreadFactory;

/**
 * Marks the threads that run the link's work (NOTIFY handling, renewals, the probe, full reads and listener calls).
 * The command layer's locks refuse to be taken on a marked thread: that is how "link threads take none of T, C or
 * V" (STEP-4, lock rule 8) holds by checking, not just by convention.
 */
public final class LinkThreads {

    private static final ThreadLocal<Boolean> MARKED = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private LinkThreads() {
    }

    /**
     * Wraps a thread factory so that every thread it makes is a link thread.
     *
     * @param factory makes the threads
     * @return a factory whose threads are marked
     */
    public static ThreadFactory marking(ThreadFactory factory) {
        return task -> factory.newThread(() -> {
            MARKED.set(Boolean.TRUE);
            try {
                task.run();
            } finally {
                MARKED.remove();
            }
        });
    }

    /**
     * Tells whether the calling thread is a link thread.
     *
     * @return true on a marked thread
     */
    public static boolean isLinkThread() {
        return MARKED.get();
    }
}
