package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A null that has stood since a restart is a value: what comes after it was seen happening. */
class SettlingTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String TWO = "epoch-two";
    private static final String ROWS = "SELECT seq || ' ' || origin || ' ' || coalesce(found, '-') || ' ' "
        + "|| coalesce(not_before, '-') FROM event WHERE epoch = 'epoch-two' ORDER BY id";
    private static final String HEARD = "2027-01-10T08:00:10.000Z";
    private static final String SONG = "{\"title\":\"Invented Song\"}";
    private static final String OTHER = "{\"title\":\"Another Song\"}";

    @TempDir
    Path folder;

    private static String room(boolean online, String volume, String track) {
        return Fixture.state("{\"online\":" + online + ",\"volume\":" + volume + ",\"track\":" + track + "}", "null");
    }

    private static String gone() {
        return Fixture.state("{\"online\":false,\"gone\":true}", "null");
    }

    /** A room in one run, then its service restarts, five minutes of which the history does not hear. */
    private static HistoryStore restarted(Fixture fixture, String before) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, before);
        fixture.advance(Duration.ofSeconds(10));
        store.heartbeat(Fixture.SONOS);
        store.disconnected(Fixture.SONOS);
        fixture.advance(Duration.ofMinutes(5));
        fixture.snapshot(store, Fixture.SONOS, TWO, 1, LOUNGE, Fixture.state("null", "null"));
        return store;
    }

    private static void send(Fixture fixture, HistoryStore store, Duration after, long seq, String data)
            throws StoreException {
        fixture.advance(after);
        store.event(fixture.header(Fixture.SONOS, "state", TWO, seq, LOUNGE), data);
    }

    @Test
    void musicHoursAfterAnIdleRoomRestartedIsLive() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(true, "20", "null"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(true, "20", "null"));
            send(fixture, store, Duration.ofHours(4), 3, room(true, "20", SONG));

            assertThat(fixture.query(ROWS)).isEqualTo("2 live - -,3 live - -");
        }
    }

    @Test
    void theSameThirtySecondsAfterTheRestartIsFound() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(true, "20", "null"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(true, "20", "null"));
            send(fixture, store, Duration.ofSeconds(30), 3, room(true, "20", SONG));

            assertThat(fixture.query(ROWS)).isEqualTo("2 live - -,3 live {\"track\":" + SONG + "} " + HEARD);
        }
    }

    @Test
    void whatWasClearedInTheGapIsFoundClearedOnceTheNullHasStood() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(true, "20", SONG))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(true, "20", "null"));
            send(fixture, store, Duration.ofSeconds(119), 3, room(true, "21", "null"));
            assertThat(fixture.query(ROWS)).isEqualTo("2 live - -,3 live - -");
            send(fixture, store, Duration.ofSeconds(1), 4, room(true, "22", "null"));

            assertThat(fixture.query(ROWS)).isEqualTo("2 live - -,3 live - -,4 live {\"track\":null} " + HEARD);
        }
    }

    @Test
    void aClearingAndTheNextValueOnOneRowAreToldApart() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(true, "20", SONG))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(true, "20", "null"));
            send(fixture, store, Duration.ofHours(1), 3, room(true, "20", OTHER));

            assertThat(fixture.query(ROWS)).isEqualTo("2 live - -,3 live {\"track\":null} " + HEARD);
        }
    }

    @Test
    void aSnapshotJudgesTheStoodNullTooAndItsValueIsFound() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(true, "20", SONG))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(true, "20", "null"));
            fixture.advance(Duration.ofHours(1));
            fixture.snapshot(store, Fixture.SONOS, TWO, 90, LOUNGE, room(true, "20", OTHER));

            assertThat(fixture.query(ROWS)).startsWith("2 live - -,90 snapshot {\"track\":" + OTHER + "} ");
        }
    }

    @Test
    void anOfflineRoomDoesNotSettleSoWhatItIsBackWithIsFound() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(true, "20", "null"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(false, "null", "null"));
            send(fixture, store, Duration.ofHours(3), 3, room(true, "35", "null"));

            assertThat(fixture.query(ROWS)).isEqualTo(
                "2 live {\"online\":false} " + HEARD + ",3 live {\"volume\":35} " + HEARD);
        }
    }

    @Test
    void goingOfflineBeforeSettlingStartsTheWaitAgain() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(true, "20", "null"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(true, "null", "null"));
            send(fixture, store, Duration.ofMinutes(1), 3, room(false, "null", "null"));
            send(fixture, store, Duration.ofHours(3), 4, room(true, "35", "null"));

            assertThat(fixture.query(ROWS)).endsWith("4 live {\"volume\":35} " + HEARD);
        }
    }

    @Test
    void aClockThatStepsBackNeitherUnsettlesNorPutsOffSettling() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(true, "20", "null"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(true, "null", "null"));
            fixture.clock.jumpTo(Fixture.START);
            send(fixture, store, Duration.ofSeconds(1), 3, room(true, "null", "null"));
            send(fixture, store, Duration.ofMinutes(2), 4, room(true, "20", "null"));
            fixture.clock.jumpTo(Fixture.START.minus(Duration.ofHours(1)));
            send(fixture, store, Duration.ofSeconds(1), 5, room(true, "20", SONG));

            assertThat(fixture.query(ROWS))
                .isEqualTo("2 live - -,3 live - -,4 live {\"volume\":null} " + HEARD + ",5 live - -");
        }
    }

    @Test
    void theWaitIsInTheFileSoItSurvivesAKill() throws Exception {
        Fixture fixture = new Fixture(folder);
        HistoryStore killed = restarted(fixture, room(true, "20", "null"));
        send(fixture, killed, Duration.ofSeconds(1), 2, room(true, "20", "null"));

        try (HistoryStore next = fixture.opened()) {
            send(fixture, next, Duration.ofHours(4), 3, room(true, "20", SONG));

            assertThat(fixture.query(ROWS)).isEqualTo("2 live - -,3 live - -");
        }
        killed.close();
    }

    @Test
    void aRoomBackFromGoneSaysSoAtOnceSoLeavingAgainIsAChange() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, gone())) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(true, "20", "null"));
            send(fixture, store, Duration.ofSeconds(5), 3, gone());

            assertThat(fixture.query("SELECT json_type(found, '$.gone') FROM event WHERE seq = 2 AND "
                + "epoch = 'epoch-two'")).isEqualTo("null");
            assertThat(fixture.query(ROWS)).endsWith("3 live - -");
            assertThat(fixture.query("SELECT json_extract(reported, '$.gone') FROM latest")).isEqualTo("1");
        }
    }

    @Test
    void aSecondGoneInALaterRunIsAChangeOnceItsAbsenceHasStood() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, gone())) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(false, "20", "null"));
            send(fixture, store, Duration.ofSeconds(1), 3, room(true, "20", "null"));
            send(fixture, store, Duration.ofHours(1), 4, gone());

            assertThat(fixture.query(ROWS)).endsWith("4 live - -");
        }
    }
}
