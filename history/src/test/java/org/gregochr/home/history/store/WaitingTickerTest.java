package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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
                await(release);
            }
            return fixture.clock.instant();
        };
        store = new HistoryStore(new StoreSettings(fixture.file, 1_000L, fixture.free::get, clock,
            fixture.clock.ticker(), fixture.scheduler, DriverManager::getConnection));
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

    /** Runs the task while another write holds the store's lock for seventy seconds of the ticker. */
    private void behindAStuckWrite(Task task) throws InterruptedException {
        AtomicReference<Exception> failed = new AtomicReference<>();
        stick.set(true);
        Thread stuck = thread(failed, store::probe);
        stuck.start();
        await(inside);
        Thread waiting = thread(failed, task);
        waiting.start();
        while (waiting.getState() != Thread.State.WAITING) {
            Thread.onSpinWait();
        }
        fixture.advance(Duration.ofSeconds(70));
        release.countDown();
        stuck.join();
        waiting.join();
        assertThat(failed.get()).isNull();
    }

    private static Thread thread(AtomicReference<Exception> failed, Task task) {
        return new Thread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                failed.set(e);
            }
        });
    }

    private static String volume(int volume) {
        return Fixture.state("{\"volume\":" + volume + "}", "null");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
