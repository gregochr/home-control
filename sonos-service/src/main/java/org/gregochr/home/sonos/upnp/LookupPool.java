package org.gregochr.home.sonos.upnp;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** The executor outside lookups run on: a fixed number of daemon threads, so a hung resolver holds nothing else. */
final class LookupPool {

    private LookupPool() {
    }

    /**
     * Creates the pool.
     *
     * @param threads the number of threads
     * @return the pool; its threads are daemons, so they never hold the process open
     */
    static ExecutorService create(int threads) {
        AtomicInteger numbers = new AtomicInteger();
        return new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> {
            Thread thread = new Thread(task, "outside-lookup-" + numbers.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }
}
