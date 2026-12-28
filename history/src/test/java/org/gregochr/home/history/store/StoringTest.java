package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.function.LongSupplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Events: each stored once, as it came, with the position. */
class StoringTest {

    @TempDir
    Path folder;

    private Fixture fixture() {
        return new Fixture(folder);
    }

    private static HistoryStore started(Fixture fixture) throws StoreException {
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 10);
        return store;
    }

    @Test
    void anEventIsStoredWithItsTextAsGivenAndThePositionMoves() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = started(fixture)) {
            fixture.advance(Duration.ofMillis(1_500));
            String data = "{ \"name\":\"radio-cut\", \"durationMs\":20.0, \"unknown\":1.0000000000000000001 }";
            store.event(fixture.header(Fixture.SONOS, "occurrence", Fixture.EPOCH, 14, "household/home"), data);

            assertThat(store.events(0, 10)).singleElement().satisfies(row -> {
                assertThat(row.data()).isEqualTo(data);
                assertThat(row.header().type()).isEqualTo("occurrence");
                assertThat(row.header().resource()).isEqualTo("household/home");
                assertThat(row.header().eventId()).isEqualTo(Fixture.EPOCH + "-14");
                assertThat(row.received()).isEqualTo("2027-01-10T08:00:01.500Z");
                assertThat(row.origin()).isEqualTo("live");
                assertThat(row.notBefore()).isNull();
                assertThat(row.skipped()).isEqualTo(3);
                assertThat(row.thinned()).isZero();
            });
            assertThat(fixture.query("SELECT ts FROM event")).isEqualTo("2027-01-10T08:00:01.500Z");
            assertThat(store.followed(Fixture.SONOS)).map(Followed::lastEventId).contains(Fixture.EPOCH + "-14");
        }
    }

    @Test
    void aReplayedEventAndAnEarlierOneAreNotStoredAgain() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = started(fixture)) {
            fixture.state(store, Fixture.SONOS, 12, "rooms/lounge", Fixture.room(5, "Invented Song"));
            fixture.state(store, Fixture.SONOS, 12, "rooms/lounge", Fixture.room(6, "Invented Song"));
            fixture.state(store, Fixture.SONOS, 11, "rooms/study", Fixture.room(7, "Invented Song"));

            assertThat(store.events(0, 10)).hasSize(1);
            assertThat(store.followed(Fixture.SONOS)).map(Followed::seq).contains(12L);
        }
    }

    @Test
    void theSameSeqFromTwoServicesIsTwoEvents() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = started(fixture)) {
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 10);
            fixture.state(store, Fixture.SONOS, 11, "rooms/lounge", Fixture.room(5, "Invented Song"));
            fixture.state(store, Fixture.HUE, 11, "rooms/lounge", Fixture.state("{\"on\":true}", "null"));

            assertThat(store.events(0, 10)).extracting(row -> row.header().service())
                .containsExactly("sonos", "hue");
            assertThat(store.streams()).extracting(Followed::service).containsExactly("hue", "sonos");
            assertThat(store.events(1, 10)).hasSize(1);
            assertThat(store.events(0, 1)).hasSize(1);
        }
    }

    @Test
    void aCommandIsReadThroughTheViewAndAnUnknownTypeIsKept() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = started(fixture)) {
            store.event(fixture.header(Fixture.SONOS, "command", Fixture.EPOCH, 11, "rooms/lounge"),
                "{\"commandId\":\"c-1\",\"command\":\"play\",\"status\":\"failed\",\"clientId\":\"deck\","
                    + "\"problem\":{\"type\":\"urn:home-control:problem:device-timeout\"}}");
            store.event(fixture.header(Fixture.SONOS, "something-new", Fixture.EPOCH, 12, null), "not json");

            assertThat(fixture.query("SELECT command_id || ' ' || command || ' ' || status || ' ' || client_id"
                + " || ' ' || problem FROM command"))
                .isEqualTo("c-1 play failed deck urn:home-control:problem:device-timeout");
            assertThat(store.events(0, 10)).extracting(row -> row.header().type() + "|" + row.header().resource()
                + "|" + row.data()).last().isEqualTo("something-new||not json");
        }
    }

    @Test
    void aStateThatNamesNoResourceIsKeptAsItCame() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = started(fixture)) {
            store.event(fixture.header(Fixture.SONOS, "state", Fixture.EPOCH, 11, null), "{}");
            store.disconnected(Fixture.SONOS);

            assertThat(Fixture.lines(store)).containsExactly(" live 11 0");
            assertThat(store.streams()).extracting(Followed::connected).containsExactly(false);
        }
    }

    @Test
    void aSecondFindAtTheSamePositionKeepsTheOneStored() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, "rooms/lounge", Fixture.room(5, "Invented Song"));
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, "rooms/lounge", Fixture.room(6, "Invented Song"));
            fixture.state(store, Fixture.SONOS, 4, "rooms/lounge", Fixture.room(7, "Invented Song"));

            assertThat(Fixture.lines(store)).containsExactly("rooms/lounge snapshot 3 0", "rooms/lounge live 4 0");
        }
    }

    @Test
    void aReportOfNothingAndAStateThatCannotBeReadChangeNothingThatIsKnown() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = started(fixture)) {
            fixture.state(store, Fixture.SONOS, 11, "rooms/lounge", Fixture.room(5, "Invented Song"));
            fixture.state(store, Fixture.SONOS, 12, "rooms/lounge", Fixture.state("null", "null"));
            fixture.state(store, Fixture.SONOS, 13, "rooms/lounge", "not json");

            assertThat(Fixture.lines(store)).containsExactly("rooms/lounge live 11 0", "rooms/lounge live 12 0",
                "rooms/lounge live 13 0");
            assertThat(fixture.query("SELECT reported FROM latest")).contains("\"volume\":5");
        }
    }

    @Test
    void anEventBeforeASnapshotOfItsEpochIsRefusedAndNothingIsKept() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = fixture.opened()) {
            assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, 1, "rooms/lounge", "{}"))
                .isInstanceOf(IllegalStateException.class);
            fixture.snapshot(store, Fixture.SONOS, "epoch-two", 1);
            assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, 2, "rooms/lounge", "{}"))
                .isInstanceOf(IllegalStateException.class);

            assertThat(store.events(0, 10)).isEmpty();
            assertThat(store.followed(Fixture.SONOS)).map(Followed::seq).contains(1L);
        }
    }

    @Test
    void theReadsSeeWhatIsCommittedAndTheirConnectionCannotWrite() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = started(fixture)) {
            assertThat(List.of(store.gaps().size(), store.streams().size())).containsExactly(1, 1);
        }
        Database database = new Database(new StoreSettings(fixture.file, 0, fixture.free::get, fixture.clock,
            fixture.clock.ticker(), fixture.scheduler, fixture.opener));
        Database.Work<Integer> deleting = connection -> {
            try (var statement = connection.createStatement()) {
                return statement.executeUpdate("DELETE FROM stream");
            }
        };
        assertThatThrownBy(() -> database.read(deleting)).isInstanceOfSatisfying(StoreException.class,
            failure -> assertThat(failure.trouble()).isEqualTo(Trouble.CANNOT_WRITE));
        assertThat(fixture.query("SELECT count(*) FROM stream")).isEqualTo("1");
    }

    @Test
    void aHeaderAndAPathThatCannotBeUsedAreRefused() {
        Fixture fixture = new Fixture(folder);
        assertThatThrownBy(() -> fixture.header(Fixture.SONOS, "state", Fixture.EPOCH, -1, null))
            .isInstanceOf(IllegalArgumentException.class);
        Path options = folder.resolve("a?mode=ro");
        LongSupplier ticker = fixture.clock.ticker();
        assertThatThrownBy(() -> StoreSettings.of(options, fixture.clock, ticker, fixture.scheduler))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theRunningSettingsAskTheDiskAndCannotAskAFolderThatIsNotThere() {
        Fixture fixture = new Fixture(folder);
        StoreSettings settings = StoreSettings.of(fixture.file, fixture.clock, fixture.clock.ticker(),
            fixture.scheduler);
        assertThat(settings.minFreeBytes()).isEqualTo(5_368_709_120L);
        assertThat(settings.freeBytes().getAsLong()).isPositive();
        assertThat(StoreSettings.of(folder.resolve("missing/history.db"), fixture.clock, fixture.clock.ticker(),
            fixture.scheduler).freeBytes().getAsLong()).isNegative();
        try (HistoryStore store = new HistoryStore(StoreSettings.of(folder.resolve("missing/history.db"),
                fixture.clock, fixture.clock.ticker(), fixture.scheduler))) {
            assertThatThrownBy(store::open).isInstanceOfSatisfying(StoreException.class,
                failure -> assertThat(failure.trouble()).isEqualTo(Trouble.CANNOT_WRITE));
        }
    }

    @Test
    void whatIsKeptOfAResourceNeverPointsAtNoStoredState() throws Exception {
        Fixture fixture = fixture();
        try (HistoryStore store = started(fixture)) {
            Database database = new Database(new StoreSettings(fixture.file, 0, fixture.free::get, fixture.clock,
                fixture.clock.ticker(), fixture.scheduler, fixture.opener));
            database.write(connection -> {
                new Writer(connection).latest(Fixture.SONOS, "rooms/lounge",
                    new Writer.Latest(0, "{}", null, "{}", null, Fixture.EPOCH, false));
                return null;
            });
            database.close();

            assertThat(fixture.query("SELECT count(*) FROM latest")).isEqualTo("0");
        }
    }
}
