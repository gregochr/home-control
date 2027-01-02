package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Of every public method: another thread can call after it, also after it threw, and none works once closed. */
class EveryCallTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String DATA = Fixture.state("{\"volume\":30}", "null");

    @TempDir
    Path folder;

    /** What one call does. */
    private interface Use {
        void of(Fixture fixture, HistoryStore store) throws StoreException;
    }

    /** Each public method of the store but close. */
    private enum Call {
        OPEN(true, (fixture, store) -> store.open()),
        FOLLOWED(false, (fixture, store) -> store.followed(Fixture.SONOS)),
        EVENT(true, (fixture, store) -> fixture.state(store, Fixture.SONOS, 2, LOUNGE, DATA)),
        SNAPSHOT(true, (fixture, store) -> fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, DATA)),
        HEARTBEAT(true, (fixture, store) -> store.heartbeat(Fixture.SONOS)),
        HEARTBEAT_AT(true, (fixture, store) -> store.heartbeat(Fixture.SONOS, fixture.clock.instant())),
        PAUSING(false, (fixture, store) -> store.pausing(Fixture.SONOS, Trouble.DISK_LOW)),
        SKIPPED(false, (fixture, store) -> store.skipped(Fixture.SONOS)),
        DISCONNECTED(true, (fixture, store) -> store.disconnected(Fixture.SONOS)),
        PAUSED(true, (fixture, store) -> store.paused(Fixture.SONOS)),
        UNREADABLE(false, (fixture, store) -> store.unreadable(Fixture.SONOS)),
        PROBE(true, (fixture, store) -> store.probe()),
        EVENTS(false, (fixture, store) -> store.events(0, 10)),
        GAPS(false, (fixture, store) -> store.gaps()),
        STREAMS(false, (fixture, store) -> store.streams());

        private final boolean writes;
        private final Use use;

        Call(boolean writes, Use use) {
            this.writes = writes;
            this.use = use;
        }
    }

    private HistoryStore started(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, DATA);
        // so that a heartbeat is due to be saved
        fixture.advance(Duration.ofMinutes(2));
        return store;
    }

    /** A lock the last call did not give back keeps another thread waiting, and one of ten seconds is that. */
    private static void anotherThreadCanCall(HistoryStore store) throws InterruptedException {
        Thread other = new Thread(() -> {
            try {
                store.probe();
            } catch (StoreException | IllegalStateException e) {
                // only that it comes back is asked
            }
        });
        other.setDaemon(true);
        other.start();
        assertThat(other.join(Duration.ofSeconds(10))).as("another thread's call came back").isTrue();
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    void anotherThreadCanCallAfterIt(Call call) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            call.use.of(fixture, store);

            anotherThreadCanCall(store);
        }
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    void anotherThreadCanCallAfterItFailedForAFullDisk(Call call) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            fixture.free.set(0);
            if (call.writes) {
                assertThatThrownBy(() -> call.use.of(fixture, store)).isInstanceOf(StoreException.class);
            } else {
                call.use.of(fixture, store);
            }

            anotherThreadCanCall(store);
        }
    }

    @ParameterizedTest
    @EnumSource(Call.class)
    void onceClosedItThrowsAndKeepsNobodyWaiting(Call call) throws Exception {
        Fixture fixture = new Fixture(folder);
        HistoryStore store = started(fixture);
        store.close();

        assertThatThrownBy(() -> call.use.of(fixture, store)).isInstanceOf(IllegalStateException.class)
            .hasMessage("The history's store is closed");
        anotherThreadCanCall(store);
    }
}
