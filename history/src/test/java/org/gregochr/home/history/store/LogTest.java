package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** The start and end lines of a trouble, whichever write it was, and what a trouble leaves to blame. */
class LogTest {

    private static final String LOW = "history store: disk-low (under the free-space floor)";
    private static final String ENDED = "history store: disk-low has ended";

    @TempDir
    Path folder;

    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void capture() {
        logger = (Logger) LoggerFactory.getLogger("org.gregochr.home.history");
        logged.start();
        logger.addAppender(logged);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logged);
    }

    private List<String> ends() {
        return logged.list.stream().map(ILoggingEvent::getFormattedMessage)
            .filter(line -> line.endsWith("has ended")).toList();
    }

    private static HistoryStore started(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        return store;
    }

    private static void full(Fixture fixture, Write write) {
        fixture.free.set(0);
        assertThatThrownBy(write::run).isInstanceOf(StoreException.class).hasMessage(LOW);
        fixture.free.set(1_000);
    }

    /** A write that may fail. */
    private interface Write {
        void run() throws StoreException;
    }

    @Test
    void aStoredSnapshotEndsTheTroubleOfASave() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            full(fixture, () -> store.disconnected(Fixture.SONOS));

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 2);

            assertThat(ends()).containsExactly(ENDED);
        }
    }

    @Test
    void anyWriteThatWorksEndsTheTroubleOfAProbe() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            full(fixture, store::probe);

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 2);

            assertThat(ends()).containsExactly(ENDED);
        }
    }

    @Test
    void anyWriteThatWorksEndsTheTroubleOfAnOpen() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.store()) {
            full(fixture, store::open);

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 2);

            assertThat(ends()).containsExactly(ENDED);
        }
    }

    @Test
    void theTroubleOfTwoServicesEndsOnlyWhenBothHaveBeenStored() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            fixture.free.set(0);
            store.unreadable(Fixture.SONOS);
            store.unreadable(Fixture.HUE);
            fixture.free.set(1_000);

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 2);
            assertThat(ends()).isEmpty();
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1);

            assertThat(ends()).containsExactly(ENDED);
        }
    }

    @Test
    void aWriteThatFailsInAnotherWayEndsItsEarlierTrouble() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            full(fixture, store::probe);
            fixture.free.set(-1);

            assertThatThrownBy(store::probe).isInstanceOf(StoreException.class);

            assertThat(ends()).containsExactly(ENDED);
        }
    }

    @Test
    void aStoreThatHasWrittenBlamesAServiceOnlyForItsOwnLoss() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = started(fixture)) {
            fixture.advance(Duration.ofMinutes(1));
        }
        try (HistoryStore store = fixture.opened()) {
            full(fixture, store::probe);

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9);

            assertThat(store.gaps()).last().extracting(Gap::reason).isNotEqualTo("disk");
        }
    }
}
