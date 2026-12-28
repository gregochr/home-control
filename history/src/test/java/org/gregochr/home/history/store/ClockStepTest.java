package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A clock set back while connected leaves no gap, and no moment of the old clock to date a later find by. */
class ClockStepTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String KITCHEN = "rooms/kitchen";
    private static final String FOUND = "SELECT coalesce(found, '-') FROM event ORDER BY id DESC LIMIT 1";
    private static final String NOT_DATED = "{\"volume\":null}";
    private static final String FROM_TEN = "{\"volume\":\"2027-01-10T10:00:00.000Z\"}";
    private static final String UNKNOWN = Fixture.state("{\"unknown\":[\"volume\"]}", "null");

    @TempDir
    Path folder;

    private static Instant at(String time) {
        return Instant.parse("2027-01-10T" + time + "Z");
    }

    private static String volume(int volume) {
        return Fixture.state("{\"volume\":" + volume + "}", "null");
    }

    private static void event(HistoryStore store, long seq, String time, String resource, String data)
            throws StoreException {
        store.event(new EventHeader(Fixture.SONOS, "state", Fixture.EPOCH, seq, at(time), resource, "id"), data);
    }

    /** A store whose sonos stream has a snapshot at eight. */
    private static HistoryStore atEight(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, volume(20));
        return store;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        09:00:05.000 | {"volume":null}
        09:59:58.999 | {"volume":null}
        09:59:59.000 | {"volume":"2027-01-10T10:00:00.000Z"}
        09:59:59.500 | {"volume":"2027-01-10T10:00:00.000Z"}
        """)
    void anEventMoreThanASecondEarlierThanLastHeardKeepsNoMoment(String time, String found) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.heartbeat(Fixture.SONOS, at("10:00:00.000"));
            event(store, 2, time, LOUNGE, UNKNOWN);
            event(store, 3, "10:05:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo(found);
        }
    }

    /** One member was already unsure, and one resource already broken as a whole, when the clock stepped. */
    @Test
    void theMomentsOfEveryResourceOfTheServiceGoWithTheStep() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            event(store, 2, "08:00:00.000", KITCHEN, volume(5));
            event(store, 3, "08:00:00.000", LOUNGE, UNKNOWN);
            store.unreadable(Fixture.SONOS);
            event(store, 5, "07:00:00.000", "household/home", Fixture.state("{\"online\":true}", "null"));

            event(store, 6, "08:30:00.000", KITCHEN, volume(6));
            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
            event(store, 7, "08:31:00.000", LOUNGE, volume(30));
            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    @Test
    void aHeartbeatAnHourBackIsSavedAtOnceAndKeepsNoMoment() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            event(store, 2, "10:00:00.000", LOUNGE, UNKNOWN);
            store.heartbeat(Fixture.SONOS, at("09:00:00.000"));

            assertThat(fixture.query("SELECT last_heard FROM stream")).isEqualTo("2027-01-10T09:00:00.000Z");
            event(store, 3, "10:05:00.000", LOUNGE, volume(30));
            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    @Test
    void aHeartbeatAfterTheHistoryRestartsIsMeasuredAgainstTheFile() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            event(store, 2, "08:00:00.000", LOUNGE, UNKNOWN);
            store.disconnected(Fixture.SONOS);
        }
        try (HistoryStore store = fixture.opened()) {
            store.heartbeat(Fixture.SONOS, at("07:00:00.000"));
            event(store, 3, "08:30:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    /** Nothing was missed, so what the next event shows changed was seen happening. */
    @Test
    void aChangeInTheFirstEventAfterTheStepIsLive() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.heartbeat(Fixture.SONOS, at("10:00:00.000"));
            event(store, 2, "09:00:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo("-");
        }
    }

    @Test
    void whatWasUnknownBeforeTheStepAndSaidAfterItIsFoundWithNoMoment() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            event(store, 2, "08:00:00.000", LOUNGE, UNKNOWN);
            event(store, 3, "07:00:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    /** At the saved position nothing was missed either: no gap, no break, and no moment from the old clock. */
    @Test
    void aSnapshotAtTheSavedPositionWithTheClockBackBreaksNothingAndKeepsNoMoment() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            event(store, 2, "08:00:00.000", LOUNGE, UNKNOWN);
            store.snapshot(new EventHeader(Fixture.SONOS, "snapshot", Fixture.EPOCH, 2, at("07:00:00.000"), null,
                "id"), "{\"resources\":{\"rooms/lounge\":" + UNKNOWN + "}}");
            event(store, 3, "08:30:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
            assertThat(store.gaps()).extracting(Gap::reason).containsExactly("first");
        }
    }

    /** What was last heard is what is in memory: the file is saved at most once a minute. */
    @Test
    void aHeartbeatIsMeasuredAgainstWhatWasHeardLastSavedOrNot() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            event(store, 2, "10:00:00.000", LOUNGE, UNKNOWN);
            store.heartbeat(Fixture.SONOS, at("11:00:00.000"));
            store.heartbeat(Fixture.SONOS, at("10:30:00.000"));
            event(store, 3, "10:35:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    @Test
    void aLaterHeartbeatAfterTheHistoryRestartsKeepsTheMoments() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            event(store, 2, "10:00:00.000", LOUNGE, UNKNOWN);
        }
        try (HistoryStore store = fixture.opened()) {
            store.heartbeat(Fixture.SONOS, at("10:01:00.000"));
            event(store, 3, "10:05:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo("{\"volume\":\"2027-01-10T08:00:00.000Z\"}");
        }
    }

    @Test
    void aHeartbeatThatIsNotDueWritesNothing() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.advance(Duration.ofMinutes(2));
            store.heartbeat(Fixture.SONOS, at("08:02:00.000"));
            fixture.free.set(0);
            store.heartbeat(Fixture.SONOS, at("08:02:10.000"));
            fixture.free.set(1_000_000_000L);

            assertThat(fixture.query("SELECT last_heard FROM stream")).isEqualTo("2027-01-10T08:02:00.000Z");
        }
    }

    @Test
    void onceSomethingIsStoredAgainTheHeartbeatsMoveWhatWasLastHeard() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.unreadable(Fixture.SONOS);
            event(store, 3, "08:01:00.000", LOUNGE, volume(30));
            fixture.advance(Duration.ofMinutes(2));
            store.heartbeat(Fixture.SONOS, at("08:03:00.000"));

            assertThat(fixture.query("SELECT last_heard FROM stream")).isEqualTo("2027-01-10T08:03:00.000Z");
        }
    }

    /** A replay is older than what was heard, and is not the clock's doing. */
    @Test
    void anEventThatComesAgainIsNoStep() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            event(store, 2, "09:00:00.000", LOUNGE, volume(21));
            event(store, 3, "10:00:00.000", LOUNGE, volume(22));
            event(store, 2, "09:00:00.000", LOUNGE, volume(21));
            event(store, 4, "10:01:00.000", LOUNGE, UNKNOWN);
            event(store, 5, "10:05:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo("{\"volume\":\"2027-01-10T10:00:00.000Z\"}");
        }
    }

    /** The heartbeats behind a refused event move nothing, so the same event again is not earlier than last heard. */
    @Test
    void aRefusedEventThatComesAgainIsNoStep() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.heartbeat(Fixture.SONOS, at("10:00:00.000"));
            fixture.free.set(0);
            assertThatThrownBy(() -> event(store, 2, "10:00:30.000", LOUNGE, UNKNOWN))
                .isInstanceOf(StoreException.class);
            store.heartbeat(Fixture.SONOS, at("10:01:00.000"));
            fixture.free.set(1_000_000_000L);
            event(store, 2, "10:00:30.000", LOUNGE, UNKNOWN);
            event(store, 3, "10:05:00.000", LOUNGE, volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo(FROM_TEN);
        }
    }
}
