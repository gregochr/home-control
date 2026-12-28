package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A service says what it does not know in {@code reported.unknown}; every other member it says is said. */
class UnknownTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String TWO = "epoch-two";
    private static final String ROWS = "SELECT seq || ' ' || origin || ' ' || coalesce(found, '-') "
        + "FROM event WHERE epoch = 'epoch-two' ORDER BY id";
    private static final String KEPT = "SELECT coalesce(json_extract(reported, '$.online'), '-') || ' ' "
        + "|| coalesce(json_extract(reported, '$.volume'), '-') || ' ' "
        + "|| coalesce(json_extract(reported, '$.track'), '-') FROM latest";
    private static final String HEARD = "2027-01-10T08:00:10.000Z";
    private static final String UNREAD = "\"unknown\":[\"track\",\"volume\"],\"online\":true";

    @TempDir
    Path folder;

    private static String said(String members) {
        return Fixture.state("{" + members + "}", "null");
    }

    private static String room(int volume, String track) {
        return said("\"online\":true,\"volume\":" + volume + ",\"track\":" + track);
    }

    private static HistoryStore restarted(Fixture fixture, String before) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, before);
        fixture.advance(Duration.ofSeconds(10));
        store.heartbeat(Fixture.SONOS, fixture.clock.instant());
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
    void aResourceFirstSeenWithoutAReportedStateSaysNothingUntilItHasOne() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, Fixture.state("null", "null"));
            assertThat(fixture.query("SELECT count(*) FROM latest WHERE silent IS NULL")).isEqualTo("1");
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 2, LOUNGE,
                said("\"unknown\":[\"online\"],\"online\":false"));
            fixture.state(store, Fixture.SONOS, 3, LOUNGE, room(20, "null"));

            assertThat(fixture.query("SELECT group_concat(origin || ' ' || coalesce(found, '-'), ',') "
                + "FROM event"))
                // the first saying of "online" at all: found, with no time it was ever surely anything else
                .isEqualTo("snapshot -,snapshot -,live {\"online\":null}");
        }
    }

    @Test
    void aFirstReadThatFailsForTenMinutesShowsAsUnknownAndThenAsFoundNeverAsCleared() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(20, "\"one\""))) {
            send(fixture, store, Duration.ofSeconds(1), 2, said(UNREAD));
            assertThat(fixture.query(KEPT)).isEqualTo("1 20 one");
            send(fixture, store, Duration.ofMinutes(10), 3, room(30, "\"one\""));

            assertThat(fixture.query(ROWS)).isEqualTo("1 snapshot -,2 live -,3 live {\"volume\":\"" + HEARD + "\"}");
            assertThat(store.events(0, 10).get(2).data()).contains("unknown");
        }
    }

    @Test
    void anIdleRoomReadAsEmptySaysSoAndItsMusicHoursLaterIsLive() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, said("\"online\":true,\"volume\":20"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, said(UNREAD));
            send(fixture, store, Duration.ofSeconds(1), 3, room(20, "null"));
            send(fixture, store, Duration.ofHours(4), 4, room(20, "\"one\""));

            assertThat(fixture.query(ROWS)).isEqualTo("1 snapshot -,2 live -,3 live -,4 live -");
        }
    }

    @Test
    void whatWasClearedInTheGapIsFoundClearedAtTheFirstRead() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(20, "\"one\""))) {
            send(fixture, store, Duration.ofSeconds(1), 2, said(UNREAD));
            send(fixture, store, Duration.ofSeconds(1), 3, said("\"online\":true,\"volume\":20"));
            send(fixture, store, Duration.ofSeconds(1), 4, room(20, "\"two\""));

            assertThat(fixture.query(ROWS))
                .isEqualTo("1 snapshot -,2 live -,3 live {\"track\":\"" + HEARD + "\"},4 live -");
        }
    }

    @Test
    void aMemberThatIsUnknownAgainKeepsItsValueWhateverItShows() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, room(20, "\"one\""))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(20, "\"one\""));
            send(fixture, store, Duration.ofSeconds(1), 3,
                said("\"unknown\":[\"track\",\"volume\"],\"online\":true,\"volume\":0,\"track\":null"));
            assertThat(fixture.query(KEPT)).isEqualTo("1 20 one");
            send(fixture, store, Duration.ofSeconds(1), 4, room(20, "\"one\""));

            assertThat(fixture.query(ROWS)).isEqualTo("1 snapshot -,2 live -,3 live -,4 live -");
        }
    }

    @Test
    void aSnapshotAfterAMemberBecameUnknownDatesItsChangeFromBeforeThat() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, room(20, "\"one\""));
            fixture.advance(Duration.ofSeconds(10));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.advance(Duration.ofMinutes(5));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 5, LOUNGE, said(UNREAD));
            fixture.advance(Duration.ofMinutes(5));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, room(30, "\"one\""));

            assertThat(store.events(0, 10)).last().satisfies(row -> {
                assertThat(row.found()).isEqualTo("{\"volume\":\"" + HEARD + "\"}");
            });
        }
    }

    @Test
    void aSongStartedBeforeARollBackIsDatedFromBeforeTheFirstRestart() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, said("\"online\":true,\"volume\":20"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, said(UNREAD));
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(1));
            fixture.snapshot(store, Fixture.SONOS, "epoch-three", 1, LOUNGE, said(UNREAD));
            fixture.advance(Duration.ofSeconds(1));
            store.event(fixture.header(Fixture.SONOS, "state", "epoch-three", 2, LOUNGE), room(20, "\"one\""));

            assertThat(store.events(0, 10)).last().satisfies(row -> {
                assertThat(row.found()).isEqualTo("{\"track\":\"" + HEARD + "\"}");
            });
        }
    }

    @Test
    void theStoredRowsAloneShowWhatEachRunSaidAndWhenAMemberWasUnknown() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, room(20, "\"one\""));
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, TWO, 1, LOUNGE, room(20, "\"one\""));
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, TWO, 5, LOUNGE, room(20, "\"one\""));
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, TWO, 9, LOUNGE,
                said("\"unknown\":[\"track\"],\"online\":true,\"volume\":20"));
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, TWO, 12, LOUNGE,
                said("\"unknown\":[\"track\"],\"online\":true,\"volume\":20"));

            assertThat(store.events(0, 10)).extracting(row -> row.header().epoch() + " " + row.header().seq()
                + " " + row.found()).containsExactly("epoch-one 1 {\"online\":null,\"volume\":null,\"track\":null}",
                    "epoch-two 1 null", "epoch-two 9 null");
        }
    }

    @Test
    void aMomentAheadOfTheRowsOwnClockCannotBeOrderedSoIsNotSaid() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, room(20, "\"one\""));
            fixture.clock.jumpTo(Fixture.START.minus(Duration.ofHours(1)));
            fixture.snapshot(store, Fixture.SONOS, TWO, 1, LOUNGE, Fixture.state("null", "null"));
            fixture.advance(Duration.ofSeconds(30));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            store.disconnected(Fixture.SONOS);
            fixture.advance(Duration.ofMinutes(20));
            fixture.snapshot(store, Fixture.SONOS, TWO, 5, LOUNGE, room(30, "\"one\""));

            // the old value held by a clock that was ahead of this row's: the two cannot be ordered
            assertThat(store.events(0, 10)).last().satisfies(row -> assertThat(row.found())
                .isEqualTo("{\"volume\":null}"));
        }
    }

    @Test
    void aSnapshotIsStoredWhenOnlyWhatIsUnknownHasChanged() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, room(20, "\"one\""));
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 5, LOUNGE, said(UNREAD));
            fixture.advance(Duration.ofSeconds(1));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 9, LOUNGE, said(UNREAD));

            assertThat(store.events(0, 10)).extracting(row -> row.header().seq()).containsExactly(1L, 5L);
        }
    }

    @Test
    void aHomeThatDoesNotYetKnowWhetherItIsOnlineRecordsNoChange() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, said("\"online\":true"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, said("\"online\":false,\"unknown\":[\"online\"]"));
            send(fixture, store, Duration.ofSeconds(5), 3, said("\"online\":true"));

            assertThat(fixture.query(ROWS)).isEqualTo("1 snapshot -,2 live -,3 live -");
            assertThat(fixture.query(KEPT)).isEqualTo("1 - -");
        }
    }

    @Test
    void aHomeThatReallyIsOfflineIsFoundOffline() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, said("\"online\":true"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, said("\"online\":false"));

            assertThat(fixture.query(ROWS)).isEqualTo("1 snapshot -,2 live {\"online\":\"" + HEARD + "\"}");
        }
    }

    @Test
    void aRoomBackFromGoneIsFoundNotGoneSoLeavingAgainIsAChange() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = restarted(fixture, said("\"online\":false,\"gone\":true"))) {
            send(fixture, store, Duration.ofSeconds(1), 2, room(20, "null"));
            send(fixture, store, Duration.ofSeconds(5), 3, said("\"online\":false,\"gone\":true"));

            assertThat(fixture.query(ROWS))
                .isEqualTo("1 snapshot -,2 live {\"online\":\"" + HEARD + "\",\"volume\":\"" + HEARD
                    + "\",\"gone\":\"" + HEARD + "\"},3 live -");
        }
    }

    @Test
    void whatIsNotYetSaidSurvivesAKill() throws Exception {
        Fixture fixture = new Fixture(folder);
        HistoryStore killed = restarted(fixture, room(20, "\"one\""));
        send(fixture, killed, Duration.ofSeconds(1), 2, said(UNREAD));

        try (HistoryStore next = fixture.opened()) {
            send(fixture, next, Duration.ofSeconds(1), 3, room(30, "\"one\""));

            assertThat(fixture.query(ROWS)).isEqualTo("1 snapshot -,2 live -,3 live {\"volume\":\"" + HEARD + "\"}");
        }
        killed.close();
    }
}
