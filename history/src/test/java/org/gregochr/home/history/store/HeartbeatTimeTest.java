package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * When a stream was last heard is what the service's own heartbeat says, never the store's clock: it may claim less
 * than was heard, never more.
 */
class HeartbeatTimeTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String LAST_HEARD = "SELECT last_heard FROM stream";

    @TempDir
    Path folder;

    private static Instant at(String time) {
        return Instant.parse("2027-01-10T" + time + "Z");
    }

    /** A store whose sonos stream has a snapshot at eight. */
    private static HistoryStore atEight(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.room(20, "a"));
        return store;
    }

    private static void snapshotAt(HistoryStore store, String time, long seq) throws StoreException {
        store.snapshot(new EventHeader(Fixture.SONOS, "snapshot", Fixture.EPOCH, seq, at(time), null, "id"),
            "{\"resources\":{}}");
    }

    @Test
    void theStreamWasLastHeardAtTheServicesTimeHoweverLateTheHeartbeatIsRead() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            fixture.advance(Duration.ofMinutes(30));
            store.heartbeat(Fixture.SONOS, at("08:01:30"));

            assertThat(fixture.query(LAST_HEARD)).isEqualTo("2027-01-10T08:01:30.000Z");
        }
    }

    @Test
    void aHeartbeatWithoutATimeLeavesWhenTheStreamWasLastHeardButShowsItConnected() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(5));
            store.heartbeat(Fixture.SONOS);

            assertThat(store.followed(Fixture.SONOS)).contains(
                new Followed("sonos", Fixture.EPOCH, 1, "2027-01-10T08:00:00.000Z", true));
            fixture.advance(Duration.ofMinutes(5));
            snapshotAt(store, "08:10:00", 50);
            assertThat(store.gaps()).last().extracting(Gap::from).isEqualTo("2027-01-10T08:00:00.000Z");
        }
    }

    @Test
    void aHeartbeatWithoutATimeKeepsWhatTheOneBeforeItSaidThoughNotYetSaved() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.heartbeat(Fixture.SONOS, at("08:00:15"));
            store.heartbeat(Fixture.SONOS);
            store.disconnected(Fixture.SONOS);

            assertThat(fixture.query(LAST_HEARD)).isEqualTo("2027-01-10T08:00:15.000Z");
        }
    }

    /**
     * An event at ten, then the service's clock steps back an hour and more: what it says it sent up to is what was
     * heard last, and the time not heard is all inside the gap.
     */
    @Test
    void aClockThatSteppedBackAfterAnEventIsFollowedByTheHeartbeats() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.event(new EventHeader(Fixture.SONOS, "state", Fixture.EPOCH, 2, at("10:00:00"), LOUNGE, "id"),
                Fixture.room(21, "a"));
            store.heartbeat(Fixture.SONOS, at("09:00:00"));
            store.heartbeat(Fixture.SONOS, at("09:30:00"));
            store.disconnected(Fixture.SONOS);
            snapshotAt(store, "09:40:00", 50);

            assertThat(store.gaps()).last().isEqualTo(new Gap("sonos", "2027-01-10T09:30:00.000Z",
                "2027-01-10T09:40:00.000Z", "too-far-behind",
                "2027-01-10T09:40:00.000Z"));
        }
    }

    @Test
    void aClockThatSteppedForwardAndThenBackWhileConnectedLeavesNoneOfTheForwardTime() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.heartbeat(Fixture.SONOS, at("10:00:00"));
            store.heartbeat(Fixture.SONOS, at("08:30:00"));
            store.heartbeat(Fixture.SONOS, at("08:45:00"));
            store.disconnected(Fixture.SONOS);
            snapshotAt(store, "08:50:00", 50);

            assertThat(store.gaps()).last().isEqualTo(new Gap("sonos", "2027-01-10T08:45:00.000Z",
                "2027-01-10T08:50:00.000Z", "too-far-behind",
                "2027-01-10T08:50:00.000Z"));
        }
    }

    /** A year of other than four digits would not sort as text, and the last of them cannot be written at all. */
    @ParameterizedTest
    @ValueSource(strings = {"-0001-12-31T23:59:59.999Z", "+10000-01-01T00:00:00Z",
        "+1000000000-12-31T23:59:59.999999999Z", "-1000000000-01-01T00:00:00Z"})
    void aTimeThatCannotBeWrittenCountsAsNone(String time) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.heartbeat(Fixture.SONOS, Instant.parse(time));
            store.disconnected(Fixture.SONOS);

            assertThat(fixture.query(LAST_HEARD)).isEqualTo("2027-01-10T08:00:00.000Z");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0000-01-01T00:00:00.000Z", "9999-12-31T23:59:59.999Z"})
    void theFirstAndLastTimesThatCanBeWrittenAreTaken(String time) throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.heartbeat(Fixture.SONOS, Instant.parse(time));
            store.disconnected(Fixture.SONOS);

            assertThat(fixture.query(LAST_HEARD)).isEqualTo(time);
        }
    }

    /** After a restart nothing may have been heard but heartbeats without a time, and the stop still says it ended. */
    @Test
    void aStreamThatGaveOnlyHeartbeatsIsSavedAsEndedByTheStop() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.disconnected(Fixture.SONOS);
        }
        try (HistoryStore store = fixture.opened()) {
            store.heartbeat(Fixture.SONOS);
            assertThat(fixture.query("SELECT connected FROM stream")).isEqualTo("1");
        }

        assertThat(fixture.query("SELECT connected FROM stream")).isEqualTo("0");
    }

    @Test
    void aDisconnectAloneDoesNotMakeTheNextHeartbeatDue() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = atEight(fixture)) {
            store.disconnected(Fixture.SONOS);
            store.heartbeat(Fixture.SONOS, at("08:00:15"));

            assertThat(store.followed(Fixture.SONOS)).map(Followed::connected).contains(false);
        }
    }
}
