package org.gregochr.home.platform.core.testing;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;

/**
 * The platform's {@link DeviceReports}, watched, for tests of how a service orders its publications from two
 * threads. Each call is written down after it returns, as {@code <thread> <what> <path> <label>=<flag> seq=<n>}, where
 * the flag is sampled just before the call and {@code n} is the store's seq just after it. One thread can be held
 * inside its first call, which a service makes while holding its publication lock, until the other is parked on that
 * lock, so a race is forced and no sleep decides it.
 */
public final class WatchingReports implements DeviceReports {

    private static final long POLL_NANOS = Duration.ofMillis(1).toNanos();

    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicBoolean armed = new AtomicBoolean();
    private final DeviceReports real;
    private final LongSupplier seq;
    private final String label;
    private final BooleanSupplier sample;
    private volatile String held = "";

    /**
     * Wraps the platform's reports.
     *
     * @param queues the service's queues
     * @param seq the store's current seq
     * @param label the name of the sampled flag in each log line
     * @param sample the flag, read just before each call
     */
    public WatchingReports(Supplier<CommandQueues> queues, LongSupplier seq, String label, BooleanSupplier sample) {
        this.real = DeviceReports.of(queues);
        this.seq = seq;
        this.label = label;
        this.sample = sample;
    }

    /**
     * Makes a thread whose uncaught exception is kept.
     *
     * @param name the thread's name, which the log shows
     * @param body what it runs
     * @param failure where its uncaught exception goes
     * @return the thread, not started
     */
    public static Thread thread(String name, Runnable body, AtomicReference<Throwable> failure) {
        return Thread.ofPlatform().name(name).uncaughtExceptionHandler((thread, error) -> failure.set(error))
            .unstarted(body);
    }

    /**
     * Waits for a condition that another thread makes true, in real time, or fails.
     *
     * @param what what is awaited, for the failure
     * @param condition the condition
     */
    public static void awaitTrue(String what, BooleanSupplier condition) {
        long deadline = System.nanoTime() + TestPatience.PATIENCE.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Timed out waiting for " + what);
            }
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    private static void await(CountDownLatch latch, String what) {
        try {
            if (!latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for " + what);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for " + what, e);
        }
    }

    private static void join(Thread thread) throws InterruptedException {
        if (!thread.join(Duration.ofSeconds(TestPatience.SECONDS))) {
            throw new AssertionError("The thread did not finish: " + thread.getName());
        }
    }

    /**
     * Runs two threads so that the first is inside its first call, holding the service's lock, while the second is
     * parked waiting for that lock, then lets the first go and waits for both.
     *
     * @param first the thread that gets the lock
     * @param second the thread that must wait for it
     * @param secondIsWaiting tells that the second thread is parked on the lock
     * @throws InterruptedException if interrupted
     */
    public void race(Thread first, Thread second, BooleanSupplier secondIsWaiting) throws InterruptedException {
        held = first.getName();
        armed.set(true);
        first.start();
        await(entered, "the first thread to be inside its first call");
        second.start();
        awaitTrue("the second thread to wait for the lock", secondIsWaiting);
        release.countDown();
        join(first);
        join(second);
    }

    /**
     * The calls made, oldest first.
     *
     * @return a copy of the log
     */
    public List<String> log() {
        synchronized (log) {
            return List.copyOf(log);
        }
    }

    /** Forgets the calls made so far. */
    public void clear() {
        log.clear();
    }

    /**
     * Asserts that the store's seq never fell, and rose by exactly one at every register and occurrence.
     *
     * @param base the seq before the first call in the log
     */
    public void assertSeqFollowsTheCalls(long base) {
        long previous = base;
        for (String line : log()) {
            long now = Long.parseLong(line.substring(line.lastIndexOf("seq=") + 4));
            boolean always = line.contains(" register ") || line.contains(" occurrence ");
            if (always ? now != previous + 1 : now < previous) {
                throw new AssertionError("seq " + now + " after " + previous + " at: " + line + " in " + log());
            }
            previous = now;
        }
    }

    /**
     * Where the first line with this text is in the log.
     *
     * @param text the text
     * @return its index
     */
    public int indexOf(String text) {
        List<String> lines = log();
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(text)) {
                return i;
            }
        }
        throw new AssertionError("No call with " + text + " in " + lines);
    }

    private String before(String what, ResourceId resource) {
        String thread = Thread.currentThread().getName();
        String line = thread + " " + what + " " + resource.path() + " " + label + "=" + sample.getAsBoolean();
        if (thread.equals(held) && armed.compareAndSet(true, false)) {
            entered.countDown();
            await(release, "the release");
        }
        return line;
    }

    @Override
    public void register(ResourceId resource) {
        String line = before("register", resource);
        real.register(resource);
        log.add(line + " seq=" + seq.getAsLong());
    }

    @Override
    public void report(ResourceId resource, ReportsOnline reported) {
        String line = before("report", resource);
        real.report(resource, reported);
        log.add(line + " seq=" + seq.getAsLong());
    }

    @Override
    public void occurrence(ResourceId resource, Object data) {
        String line = before("occurrence", resource);
        real.occurrence(resource, data);
        log.add(line + " seq=" + seq.getAsLong());
    }
}
