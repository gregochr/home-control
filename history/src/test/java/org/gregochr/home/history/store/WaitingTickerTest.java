package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Time spent waiting behind another service's stuck write is not time the service's clock missed. */
class WaitingTickerTest {

    private static final String LOUNGE = "rooms/lounge";

    @TempDir
    Path folder;

    private final AtomicBoolean stick = new AtomicBoolean();
    private final CountDownLatch inside = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch read = new CountDownLatch(1);
    private final AtomicReference<Thread> worker = new AtomicReference<>();
    private Fixture fixture;
    private HistoryStore store;

    @FunctionalInterface
    private interface Task {
        void run() throws Exception;
    }

    @BeforeEach
    void atEight() throws StoreException {
        fixture = new Fixture(folder);
        InstantSource clock = () -> {
            if (stick.compareAndSet(true, false)) {
                inside.countDown();
                // longer than the test's own wait below, which must be the one to give up
                await(release, 2 * TestPatience.SECONDS, "the stuck write is let go");
            }
            return fixture.clock.instant();
        };
        LongSupplier time = fixture.clock.ticker();
        // says when the worker has read the ticker, so no test has to guess how far it has got
        LongSupplier ticker = () -> {
            long now = time.getAsLong();
            if (Thread.currentThread() == worker.get()) {
                read.countDown();
            }
            return now;
        };
        store = new HistoryStore(new StoreSettings(fixture.file, 1_000L, fixture.free::get, clock, ticker,
            fixture.scheduler, DriverManager::getConnection));
        store.open();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, volume(20));
    }

    @Test
    void aSnapshotThatWaitsIsStillAnOrdinaryGap() throws Exception {
        fixture.advance(Duration.ofMinutes(10));
        behindAStuckWrite(() -> snapshot("08:10:00.000"));

        assertThat(store.gaps()).last().extracting(Gap::reason).isEqualTo("too-far-behind");
        store.close();
    }

    /** The ticker noted beside an event that waited is that of the call: else the next interval reads short. */
    @Test
    void anEventThatWaitsIsNotedAtTheTickerItCameIn() throws Exception {
        fixture.advance(Duration.ofSeconds(10));
        behindAStuckWrite(() -> store.event(new EventHeader(Fixture.SONOS, "state", Fixture.EPOCH, 2,
            Instant.parse("2027-01-10T08:00:10Z"), LOUNGE, "id"), volume(21)));
        fixture.advance(Duration.ofMinutes(10));
        snapshot("08:10:15.000");

        assertThat(store.gaps()).last().extracting(Gap::reason).isEqualTo("clock-moved-back");
        store.close();
    }

    private void snapshot(String time) throws StoreException {
        store.snapshot(new EventHeader(Fixture.SONOS, "snapshot", Fixture.EPOCH, 50,
            Instant.parse("2027-01-10T" + time + "Z"), null, "id"), "{\"resources\":{}}");
    }

    /**
     * Runs the task while another write holds the store's lock for seventy seconds of the ticker, which move only once
     * the task has read it. A call that read it behind the lock would never say so, and the wait for that fails.
     */
    private void behindAStuckWrite(Task task) throws InterruptedException, ExecutionException, TimeoutException {
        stick.set(true);
        FutureTask<Void> stuck = future(store::probe, inside);
        FutureTask<Void> waiting = future(task, read);
        try {
            thread(stuck).start();
            await(inside, TestPatience.SECONDS, "the stuck write holds the lock");
            // named before it starts, so that its first read of the ticker is known for its own
            worker.set(thread(waiting));
            worker.get().start();
            await(read, TestPatience.SECONDS, "the call reads the ticker before it waits for the lock");
            fixture.advance(Duration.ofSeconds(70));
        } finally {
            release.countDown();
        }
        // what a thread threw is the test's failure
        stuck.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS);
    }

    /** The task, which also counts the latch down as it ends, so that one that throws early keeps nobody waiting. */
    private static FutureTask<Void> future(Task task, CountDownLatch ending) {
        return new FutureTask<>(() -> {
            try {
                task.run();
            } finally {
                ending.countDown();
            }
            return null;
        });
    }

    private static Thread thread(FutureTask<Void> task) {
        Thread thread = new Thread(task);
        // a thread that never comes back must not hold the JVM
        thread.setDaemon(true);
        return thread;
    }

    private static String volume(int volume) {
        return Fixture.state("{\"volume\":" + volume + "}", "null");
    }

    private static void await(CountDownLatch latch, long seconds, String what) {
        try {
            assertThat(latch.await(seconds, TimeUnit.SECONDS)).as(what).isTrue();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
