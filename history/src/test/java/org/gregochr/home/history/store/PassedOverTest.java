package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** An event the store was not given, or would not take: what it lost is never taken to have been heard. */
class PassedOverTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String LAST = "SELECT origin || ' ' || coalesce(found, '-') FROM event "
        + "ORDER BY id DESC LIMIT 1";
    private static final String FOUND = "{\"volume\":\"2027-01-10T08:00:00.000Z\"}";

    @TempDir
    Path folder;

    private static String volume(int volume) {
        return Fixture.state("{\"volume\":" + volume + "}", "null");
    }

    private static HistoryStore atEight(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, volume(20));
        fixture.advance(Duration.ofMinutes(5));
        return store;
    }

    @Test
    void theGapAfterASkippedEventSaysFaultAndWhatItHeldIsFound() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.skipped(Fixture.SONOS);
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, volume(30));

            assertThat(store.gaps()).last().extracting(Gap::from, Gap::reason)
                .containsExactly("2027-01-10T08:00:00.000Z", "fault");
            assertThat(fixture.query(LAST)).isEqualTo("snapshot " + FOUND);
        }
    }

    /** The follower's next connection could not say it, but a store restarted before it keeps the break. */
    @Test
    void theBreakForASkippedEventIsInTheFile() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.skipped(Fixture.SONOS);
        }
        try (HistoryStore store = fixture.opened()) {
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void anEventWithNoSnapshotOfItsEpochLeavesWhenTheStreamWasLastHeardStanding() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            assertThatThrownBy(() -> store.event(
                fixture.header(Fixture.SONOS, "state", "another", 2, LOUNGE), volume(30)))
                .isInstanceOf(OutOfOrder.class);
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            store.disconnected(Fixture.SONOS);

            assertThat(fixture.query("SELECT last_heard FROM stream")).isEqualTo("2027-01-10T08:00:00.000Z");
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, volume(30));
            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void eachEventWithNoSnapshotOfItsEpochHasALineOfItsOwn() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(TroubleLog.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        logger.addAppender(logged);
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            for (long seq = 4; seq <= 5; seq++) {
                long next = seq;
                assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, next, LOUNGE, volume(30)))
                    .isInstanceOf(OutOfOrder.class);
            }

            assertThat(logged.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.WARN, Level.WARN);
            assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "history store: event 4 of sonos has no snapshot of its epoch; the file and the follower disagree",
                "history store: event 5 of sonos has no snapshot of its epoch; the file and the follower disagree");
        } finally {
            logger.detachAppender(logged);
        }
    }
}
