package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/**
 * After something was lost the stream is not trusted, whatever the follower does: when it was last heard stands
 * still until something is stored again, and what follows is found, not seen.
 */
class LostTest {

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

    private static void refuse(Fixture fixture, HistoryStore store, long seq) {
        fixture.free.set(0);
        assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, seq, LOUNGE, volume(30)))
            .isInstanceOf(StoreException.class);
        fixture.free.set(1_000);
    }

    private static void minuteOnWithAHeartbeat(Fixture fixture, HistoryStore store) throws StoreException {
        fixture.advance(Duration.ofMinutes(1));
        store.heartbeat(Fixture.SONOS, fixture.clock.instant());
    }

    @Test
    void afterARefusedEventTheSnapshotFindsWhatItHeld() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            refuse(fixture, store, 2);
            minuteOnWithAHeartbeat(fixture, store);
            fixture.advance(Duration.ofMinutes(4));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("snapshot " + FOUND);
            assertThat(store.gaps()).last().extracting(Gap::from, Gap::reason)
                .containsExactly("2027-01-10T08:00:00.000Z", "disk");
        }
    }

    @Test
    void afterAnUnreadableEventTheSnapshotFindsWhatItHeld() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.unreadable(Fixture.SONOS);
            minuteOnWithAHeartbeat(fixture, store);
            fixture.advance(Duration.ofMinutes(4));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("snapshot " + FOUND);
        }
    }

    @Test
    void theEventAfterAnUnreadableOneIsFoundNotSeen() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.unreadable(Fixture.SONOS);
            minuteOnWithAHeartbeat(fixture, store);
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    /** What the store holds in memory is gone with the app, so the break is written at once. */
    @Test
    void theBreakForAnUnreadableEventOutlivesARestart() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.unreadable(Fixture.SONOS);
        }
        try (HistoryStore store = fixture.opened()) {
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void anUnreadableEventThatCouldNotBeNotedAtOnceStillBreaksWhatFollows() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.free.set(0);
            store.unreadable(Fixture.SONOS);
            fixture.free.set(1_000);
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void anEventPastARefusedOneIsFoundNotSeen() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            refuse(fixture, store, 2);
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(31));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void theRefusedEventSentAgainIsSeenAsItHappened() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            refuse(fixture, store, 2);
            refuse(fixture, store, 2);
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live -");
        }
    }

    @Test
    void anAbsurdResourceIsUnreadableByItselfAndTheOthersAreStored() throws Exception {
        String[] absurd = {
            "{\"reported\":{\"volume\":" + "1".repeat(1500) + "}}",
            "{\"reported\":{\"" + "n".repeat(60_000) + "\":1}}",
            "{\"reported\":{\"deep\":" + "[".repeat(600) + "]".repeat(600) + "}}"};
        for (int number = 0; number < absurd.length; number++) {
            Fixture fixture = new Fixture(java.nio.file.Files.createDirectory(folder.resolve("run" + number)));
            try (HistoryStore store = fixture.opened()) {
                fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, absurd[number], "rooms/kitchen",
                    volume(5));

                assertThat(fixture.query("SELECT group_concat(resource) FROM event")).as("%s", number)
                    .isEqualTo("rooms/kitchen");
            }
        }
    }

    @Test
    void aSnapshotOfMoreThanEightMegabytesIsRefusedAsUnreadable() throws Exception {
        Fixture fixture = new Fixture(folder);
        String padding = "{\"reported\":{\"volume\":30},\"desired\":\"" + "x".repeat(8 * 1024 * 1024) + "\"}";
        try (HistoryStore store = atEight(fixture)) {
            assertThatThrownBy(() -> fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, padding))
                .isInstanceOf(IllegalArgumentException.class);
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void theLossIsDatedFromTheLastHeardEvenIfThatWasNotYetSaved() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.advance(Duration.ofSeconds(30));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            store.unreadable(Fixture.SONOS);
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live {\"volume\":\"2027-01-10T08:05:30.000Z\"}");
        }
    }

    @Test
    void anUnreadableEventFirstThingAfterARestartIsDatedFromWhatWasSaved() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.disconnected(Fixture.SONOS);
        }
        try (HistoryStore store = fixture.opened()) {
            store.unreadable(Fixture.SONOS);
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void aMomentTheSameAsTheRowsOwnIsSaid() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, volume(20));
            store.unreadable(Fixture.SONOS);
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void aSecondDifferentRefusedEventLeavesNoneThatCanFollowOn() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            refuse(fixture, store, 2);
            refuse(fixture, store, 3);
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void nothingFollowsOnFromBeforeARefusedSnapshot() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.free.set(0);
            assertThatThrownBy(() -> fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, volume(30)))
                .isInstanceOf(StoreException.class);
            fixture.free.set(1_000);
            fixture.state(store, Fixture.SONOS, 2, LOUNGE, volume(30));

            assertThat(fixture.query(LAST)).isEqualTo("live " + FOUND);
        }
    }

    @Test
    void aSnapshotOfExactlyEightMegabytesIsStored() throws Exception {
        Fixture fixture = new Fixture(folder);
        String start = "{\"resources\":{\"rooms/lounge\":" + volume(30) + "},\"padding\":\"";
        String data = start + "x".repeat(8 * 1024 * 1024 - start.length() - 2) + "\"}";
        try (HistoryStore store = atEight(fixture)) {
            store.snapshot(fixture.header(Fixture.SONOS, "snapshot", Fixture.EPOCH, 9, null), data);

            assertThat(fixture.query(LAST)).startsWith("snapshot ");
        }
    }

    @Test
    void aSnapshotThatCannotBeReadIsSaidOnceUntilOneIsStored() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(TroubleLog.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        logger.addAppender(logged);
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            EventHeader header = fixture.header(Fixture.SONOS, "snapshot", Fixture.EPOCH, 9, null);
            Runnable unreadable = () -> assertThatThrownBy(() -> store.snapshot(header, "{}"))
                .isInstanceOf(IllegalArgumentException.class);
            unreadable.run();
            unreadable.run();
            assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("history store: a snapshot of sonos cannot be read");

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, volume(30));
            unreadable.run();

            assertThat(logged.list).hasSize(2);
        } finally {
            logger.detachAppender(logged);
        }
    }

    /** A number no double holds cannot be compared: its resource is unreadable by itself, however it comes. */
    @ParameterizedTest
    @ValueSource(strings = {"1e400", "-1e400", "1e99999", "1.5e999999999"})
    void aNumberBeyondADoublesRangeMakesOnlyItsOwnResourceUnreadable(String number) throws Exception {
        String absurd = Fixture.state("{\"volume\":" + number + "}", "null");
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, absurd, "rooms/kitchen", volume(5));
            assertThat(fixture.query(LAST)).startsWith("snapshot ");
            assertThat(fixture.query("SELECT resource FROM event ORDER BY id DESC LIMIT 1"))
                .isEqualTo("rooms/kitchen");
            fixture.state(store, Fixture.SONOS, 10, LOUNGE, volume(20));

            fixture.state(store, Fixture.SONOS, 11, LOUNGE, absurd);
            fixture.state(store, Fixture.SONOS, 12, LOUNGE, volume(30));
            assertThat(fixture.query(LAST)).startsWith("live {\"volume\":");

            fixture.state(store, Fixture.SONOS, 13, LOUNGE, volume(20));
            store.unreadable(Fixture.SONOS);
            fixture.state(store, Fixture.SONOS, 14, LOUNGE, absurd);
            fixture.state(store, Fixture.SONOS, 15, LOUNGE, volume(30));
            assertThat(fixture.query(LAST)).startsWith("live {\"volume\":");
        }
    }

    @Test
    void theEndOfTroubleThatAnUnreadableEventMetIsSaidAndSoIsTheNext() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(TroubleLog.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        logger.addAppender(logged);
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            for (long seq = 2; seq <= 3; seq++) {
                fixture.free.set(0);
                store.unreadable(Fixture.SONOS);
                fixture.free.set(1_000);
                fixture.state(store, Fixture.SONOS, seq, LOUNGE, volume(30));
            }

            assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage).hasSize(4)
                .satisfies(lines -> assertThat(lines.get(1)).isEqualTo("history store: disk-low has ended"))
                .satisfies(lines -> assertThat(lines.get(3)).isEqualTo("history store: disk-low has ended"));
        } finally {
            logger.detachAppender(logged);
        }
    }
}
