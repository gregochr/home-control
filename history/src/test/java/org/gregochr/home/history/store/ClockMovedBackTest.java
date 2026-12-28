package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A gap over a clock set back says that where it ends is not known, and dates nothing from before it. */
class ClockMovedBackTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String HOME = "household/home";
    private static final String FOUND = "SELECT coalesce(found, '-') FROM event ORDER BY id DESC LIMIT 1";
    private static final String NOT_DATED = "{\"volume\":null}";

    @TempDir
    Path folder;

    private static Instant at(String time) {
        return Instant.parse("2027-01-10T" + time + "Z");
    }

    private static String text(String time) {
        return "2027-01-10T" + time + "Z";
    }

    private static String volume(int volume) {
        return Fixture.state("{\"volume\":" + volume + "}", "null");
    }

    /** A store whose sonos stream has a snapshot at eight. */
    private static HistoryStore atEight(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, volume(20));
        return store;
    }

    private static void snapshotAt(HistoryStore store, String epoch, String time, long seq, int volume)
            throws StoreException {
        store.snapshot(new EventHeader(Fixture.SONOS, "snapshot", epoch, seq, at(time), null, "id"),
            "{\"resources\":{\"rooms/lounge\":" + volume(volume) + "}}");
    }

    private static Gap last(HistoryStore store) throws StoreException {
        return store.gaps().get(store.gaps().size() - 1);
    }

    private static Gap movedBack(String from, String resumed) {
        return new Gap(Fixture.SONOS, text(from), null, "clock-moved-back", text(resumed));
    }

    @Test
    void aSnapshotEarlierThanTheStreamWasLastHeardEndsNowhereKnownAndDatesNothing() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.advance(Duration.ofMinutes(5));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(5));
            snapshotAt(store, Fixture.EPOCH, "07:10:00.000", 50, 30);

            assertThat(last(store)).isEqualTo(movedBack("08:05:00.000", "07:10:00.000"));
            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"08:08:00.000", "08:08:59.999"})
    void aSnapshotLaterButShortOfTheTickerByMoreThanAMinuteIsAClockSetBack(String time) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.advance(Duration.ofMinutes(10));
            snapshotAt(store, Fixture.EPOCH, time, 50, 30);

            assertThat(last(store)).isEqualTo(movedBack("08:00:00.000", time));
            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"08:09:00.000", "08:10:00.000", "08:30:00.000"})
    void aSnapshotShortByNoMoreThanAMinuteIsAnOrdinaryGap(String time) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.advance(Duration.ofMinutes(10));
            snapshotAt(store, Fixture.EPOCH, time, 50, 30);

            assertThat(last(store)).isEqualTo(new Gap(Fixture.SONOS, text("08:00:00.000"), text(time),
                "too-far-behind", text(time)));
            assertThat(fixture.query(FOUND)).isEqualTo("{\"volume\":\"2027-01-10T08:00:00.000Z\"}");
        }
    }

    @Test
    void aLongOutageOverWhichTheTwoAgreeIsAnOrdinaryGap() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.advance(Duration.ofDays(3));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 50);

            assertThat(last(store).reason()).isEqualTo("too-far-behind");
        }
    }

    /** What moves when the stream was last heard is what the ticker is measured from. */
    @Test
    void theTickerIsMeasuredFromTheLastHeartbeatOrEventThatSaidATime() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.advance(Duration.ofMinutes(10));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.advance(Duration.ofMinutes(10));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 50);
            assertThat(last(store).reason()).isEqualTo("too-far-behind");

            fixture.advance(Duration.ofMinutes(10));
            fixture.state(store, Fixture.SONOS, 51, LOUNGE, volume(21));
            fixture.advance(Duration.ofMinutes(10));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 90);
            assertThat(last(store).reason()).isEqualTo("too-far-behind");
        }
    }

    @Test
    void itIsNamedBeforeAServiceRestartAPauseAndALossOfItsOwn() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            snapshotAt(store, "epoch-two", "07:00:00.000", 1, 20);
            assertThat(last(store)).isEqualTo(movedBack("08:00:00.000", "07:00:00.000"));

            store.pausing(Fixture.SONOS, Trouble.DISK_LOW);
            snapshotAt(store, "epoch-two", "06:00:00.000", 9, 20);
            assertThat(last(store)).isEqualTo(movedBack("07:00:00.000", "06:00:00.000"));

            store.unreadable(Fixture.SONOS);
            snapshotAt(store, "epoch-two", "05:00:00.000", 19, 20);
            assertThat(last(store)).isEqualTo(movedBack("06:00:00.000", "05:00:00.000"));
        }
    }

    @Test
    void aSnapshotAtExactlyTheSavedPositionMissedNothingWhateverTheClockSays() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            snapshotAt(store, Fixture.EPOCH, "07:00:00.000", 1, 20);

            assertThat(store.gaps()).extracting(Gap::reason).containsExactly("first");
        }
    }

    /** The ticker's test is for a gap: at the saved position there is none, however long the ticker ran. */
    @Test
    void aSnapshotAtTheSavedPositionShortOfTheTickerStillDatesWhatItFinds() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            // another resource's event moves the position on, so that what the snapshot finds of this one is stored
            store.event(new EventHeader(Fixture.SONOS, "state", Fixture.EPOCH, 2, at("08:00:00.000"), HOME, "id"),
                Fixture.state("{\"online\":true}", "null"));
            fixture.advance(Duration.ofMinutes(10));
            snapshotAt(store, Fixture.EPOCH, "08:02:00.000", 2, 30);

            assertThat(fixture.query(FOUND)).isEqualTo("{\"volume\":\"2027-01-10T08:00:00.000Z\"}");
        }
    }

    /** With nothing missed there is still no telling what the old clock's moments are beside the new one's. */
    @Test
    void aSnapshotAtTheSavedPositionWithTheClockBackKeepsNoMomentOfWhatItDoesNotShow() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.snapshot(new EventHeader(Fixture.SONOS, "snapshot", Fixture.EPOCH, 1, at("07:00:00.000"), null,
                "id"), "{\"resources\":{}}");
            store.event(new EventHeader(Fixture.SONOS, "state", Fixture.EPOCH, 2, at("08:30:00.000"), LOUNGE, "id"),
                volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
            assertThat(store.gaps()).extracting(Gap::reason).containsExactly("first");
        }
    }

    /** Nothing of the stream was stored before, so there is no time to have moved back from. */
    @Test
    void aFirstSnapshotLongAfterAHeartbeatIsStillTheFirst() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.advance(Duration.ofMinutes(10));
            snapshotAt(store, Fixture.EPOCH, "08:00:00.000", 1, 20);

            assertThat(last(store).reason()).isEqualTo("first");
        }
    }

    /** A restarted service's rooms often arrive after its first snapshot, and one may have broken long before. */
    @Test
    void nothingThatComesAfterTheGapIsDatedFromBeforeIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.state(store, Fixture.SONOS, 2, "rooms/kitchen", volume(5));
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, Fixture.state("{\"unknown\":[\"volume\"]}", "null"));
            fixture.advance(Duration.ofMinutes(10));
            store.snapshot(new EventHeader(Fixture.SONOS, "snapshot", "epoch-two", 1, at("08:05:00.000"), null,
                "id"), "{\"resources\":{\"" + HOME + "\":" + volume(1) + "}}");

            store.event(new EventHeader(Fixture.SONOS, "state", "epoch-two", 2, at("08:06:00.000"), "rooms/kitchen",
                "id"), volume(6));
            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
            store.event(new EventHeader(Fixture.SONOS, "state", "epoch-two", 3, at("08:07:00.000"), LOUNGE, "id"),
                volume(30));
            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    /** A break of the whole resource keeps one moment for all its members, and that goes too. */
    @Test
    void aResourceBrokenWholeBeforeTheGapIsNotDatedEither() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.unreadable(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(10));
            store.snapshot(new EventHeader(Fixture.SONOS, "snapshot", "epoch-two", 1, at("08:05:00.000"), null,
                "id"), "{\"resources\":{}}");
            store.event(new EventHeader(Fixture.SONOS, "state", "epoch-two", 2, at("08:06:00.000"), LOUNGE, "id"),
                volume(30));

            assertThat(fixture.query(FOUND)).isEqualTo(NOT_DATED);
        }
    }

    /** A service that says no time: what its events said is all there is. */
    @Test
    void plainHeartbeatsLeaveAClockSetBackToBeSeenFromTheLastEvent() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.event(new EventHeader(Fixture.SONOS, "state", Fixture.EPOCH, 2, at("10:00:00.000"), LOUNGE, "id"),
                volume(21));
            store.heartbeat(Fixture.SONOS);
            store.heartbeat(Fixture.SONOS);
            store.disconnected(Fixture.SONOS);
            snapshotAt(store, Fixture.EPOCH, "09:50:00.000", 50, 30);

            assertThat(last(store)).isEqualTo(movedBack("10:00:00.000", "09:50:00.000"));
        }
    }

    @Test
    void afterTheHistoryRestartsASnapshotEarlierThanTheFileHeardIsStillSeen() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.disconnected(Fixture.SONOS);
        }
        try (HistoryStore store = fixture.opened()) {
            snapshotAt(store, Fixture.EPOCH, "07:00:00.000", 50, 30);

            assertThat(last(store)).isEqualTo(movedBack("08:00:00.000", "07:00:00.000"));
        }
    }

    /** The limit: the ticker of the run that last heard is gone, and the snapshot is still the later. */
    @Test
    void afterTheHistoryRestartsAClockSetBackByLessThanTheOutageCannotBeSeen() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.disconnected(Fixture.SONOS);
        }
        fixture.advance(Duration.ofMinutes(10));
        try (HistoryStore store = fixture.opened()) {
            snapshotAt(store, Fixture.EPOCH, "08:02:00.000", 50, 30);

            assertThat(last(store)).isEqualTo(new Gap(Fixture.SONOS, text("08:00:00.000"), text("08:02:00.000"),
                "too-far-behind", text("08:02:00.000")));
        }
    }
}
