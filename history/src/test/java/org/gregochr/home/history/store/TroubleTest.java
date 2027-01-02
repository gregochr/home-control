package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** Disk full, read-only, corrupt, not ours and newer: what the caller is told, and what is left alone. */
class TroubleTest {

    private static final String LOUNGE = "rooms/lounge";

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

    private List<String> lines() {
        return logged.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static void refused(StoreException failure, Trouble trouble) {
        assertThat(failure.trouble()).isEqualTo(trouble);
    }

    private static void refuses(HistoryStore store, Trouble trouble) {
        assertThatThrownBy(store::open).isInstanceOfSatisfying(StoreException.class,
            failure -> refused(failure, trouble));
    }

    @Test
    void aFullDiskKeepsNothingAndTheNextSnapshotOfEachStreamBlamesTheDisk() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1);
        }
        fixture.opener = (url, properties) -> {
            Connection connection = DriverManager.getConnection(url, properties);
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA max_page_count = 1");
            }
            return connection;
        };
        try (HistoryStore store = fixture.opened()) {
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            String big = Fixture.state("{\"track\":{\"title\":\"" + "x".repeat(200_000) + "\"}}", "null");
            assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, 2, LOUNGE, big))
                .isInstanceOfSatisfying(StoreException.class, failure -> {
                    refused(failure, Trouble.DISK_LOW);
                    assertThat(failure.getMessage()).isEqualTo("history store: disk-low (SQLiteException 13)");
                });
            assertThat(store.events(0, 10)).isEmpty();
            assertThat(store.followed(Fixture.SONOS)).map(Followed::seq).contains(1L);

            fixture.opener = DriverManager::getConnection;
            store.probe();
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 50);
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 80);

            assertThat(store.gaps()).extracting(Gap::reason)
                .containsExactly("first", "first", "disk", "too-far-behind");
        }
        assertThat(lines()).containsExactly("history store: disk-low (SQLiteException 13)",
            "history store: disk-low has ended");
    }

    @Test
    void underTheFreeSpaceFloorNothingIsWrittenAndOneLineAnHourIsLogged() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.free.set(999);
            for (int minute = 0; minute <= 90; minute += 30) {
                assertThatThrownBy(store::probe).isInstanceOfSatisfying(StoreException.class,
                    failure -> refused(failure, Trouble.DISK_LOW));
                fixture.advance(Duration.ofMinutes(30));
            }
            assertThat(lines()).hasSize(2);
            fixture.free.set(1_000);
            store.probe();
            assertThat(fixture.query("SELECT probed FROM schema_meta")).isEqualTo("2027-01-10T10:00:00.000Z");
        }
        assertThat(lines()).last().isEqualTo("history store: disk-low has ended");
    }

    @Test
    void aReadOnlyFileCannotBeWritten() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opened().close();
        fixture.opener = (url, properties) -> {
            properties.setProperty("open_mode", "1");
            return DriverManager.getConnection(url, properties);
        };
        try (HistoryStore store = fixture.store()) {
            assertThatThrownBy(store::probe).isInstanceOfSatisfying(StoreException.class,
                failure -> refused(failure, Trouble.CANNOT_WRITE));
        }
    }

    @Test
    void whatIsNotTheDisksSpaceIsNotBlamedOnIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        }
        fixture.opener = (url, properties) -> {
            properties.setProperty("open_mode", "1");
            return DriverManager.getConnection(url, properties);
        };
        try (HistoryStore store = fixture.store()) {
            assertThatThrownBy(() -> fixture.snapshot(store, Fixture.SONOS, "epoch-two", 1))
                .isInstanceOf(StoreException.class);
            fixture.opener = DriverManager::getConnection;
            fixture.snapshot(store, Fixture.SONOS, "epoch-two", 1);
            store.heartbeat(Fixture.HUE, fixture.clock.instant());

            assertThat(reasonsOf(store, Fixture.SONOS)).containsExactly("first", "cannot-write");
        }
    }

    @Test
    void aCorruptFileIsLeftAsItIsAndNeverTriedAgain() throws Exception {
        Fixture fixture = new Fixture(folder);
        byte[] rubbish = "this is not a database at all, and long enough to have a header".repeat(100)
            .getBytes(StandardCharsets.UTF_8);
        Files.write(fixture.file, rubbish);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.BAD_FILE);
            assertThat(Files.readAllBytes(fixture.file)).isEqualTo(rubbish);
            Files.delete(fixture.file);
            refuses(store, Trouble.BAD_FILE);
            assertThatThrownBy(() -> store.events(0, 1)).isInstanceOfSatisfying(StoreException.class,
                failure -> refused(failure, Trouble.BAD_FILE));
            assertThat(fixture.file).doesNotExist();
        }
        assertThat(lines()).hasSize(1).allSatisfy(line -> assertThat(line).doesNotContain("history.db"));
    }

    @Test
    void corruptionFoundLaterStopsItToo() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opened().close();
        Database database = new Database(new StoreSettings(fixture.file, 0, fixture.free::get, fixture.clock,
            fixture.clock.ticker(), fixture.scheduler, fixture.opener));
        Database.Work<Void> corrupt = connection -> {
            throw new SQLException("page 7 of a table", "XX", 11);
        };

        assertThatThrownBy(() -> database.write(corrupt)).isInstanceOfSatisfying(StoreException.class, failure -> {
            refused(failure, Trouble.BAD_FILE);
            assertThat(failure.getMessage()).doesNotContain("page 7");
        });
        Database.Work<Void> fine = connection -> null;
        assertThatThrownBy(() -> database.write(fine)).isInstanceOfSatisfying(StoreException.class,
            failure -> refused(failure, Trouble.BAD_FILE));
        assertThat(Trouble.BAD_FILE.permanent()).isTrue();
        assertThat(Trouble.DISK_LOW.permanent()).isFalse();
        assertThat(Trouble.CANNOT_WRITE.permanent()).isFalse();
    }

    @Test
    void aFileWithOnlyAVersionOrOnlyAMarkIsNotOursEither() throws Exception {
        for (String pragma : List.of("PRAGMA user_version = 1", "PRAGMA application_id = 7")) {
            Fixture fixture = new Fixture(Files.createTempDirectory(folder, "theirs"));
            fixture.execute(pragma);
            try (HistoryStore store = fixture.store()) {
                refuses(store, Trouble.BAD_FILE);
            }
        }
    }

    @Test
    void anotherProgramsDatabaseIsNotChanged() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.execute("CREATE TABLE theirs (x)");
        byte[] before = Files.readAllBytes(fixture.file);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.BAD_FILE);
        }
        assertThat(Files.readAllBytes(fixture.file)).isEqualTo(before);
    }

    @Test
    void aNewFileIsMarkedVersionedAndWrittenAhead() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            assertThat(fixture.query("PRAGMA application_id")).isEqualTo(String.valueOf(Schema.APPLICATION_ID));
            assertThat(fixture.query("PRAGMA user_version")).isEqualTo("1");
            assertThat(fixture.query("PRAGMA journal_mode")).isEqualTo("wal");
        }
    }

    @Test
    void aNewerSchemaThatStillAllowsThisAppIsWritten() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opened().close();
        fixture.execute("PRAGMA user_version = 2");
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
            assertThat(fixture.query("PRAGMA user_version")).isEqualTo("2");
        }
    }

    @Test
    void aNewerSchemaThatForbidsItIsLeftAloneAndNotRead() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opened().close();
        fixture.execute("PRAGMA user_version = 2", "UPDATE schema_meta SET oldest_writer = 2");
        byte[] before = Files.readAllBytes(fixture.file);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.SCHEMA_NEWER);
            assertThatThrownBy(store::streams).isInstanceOfSatisfying(StoreException.class,
                failure -> refused(failure, Trouble.SCHEMA_NEWER));
        }
        assertThat(Files.readAllBytes(fixture.file)).isEqualTo(before);
        assertThat(Trouble.SCHEMA_NEWER.wire()).isEqualTo("schema-newer");
    }

    @Test
    void aConnectionThatFailsToCloseDoesNotStopTheStop() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opener = (url, properties) -> {
            Connection real = DriverManager.getConnection(url, properties);
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                    if ("close".equals(method.getName())) {
                        real.close();
                        throw new SQLException("page 9");
                    }
                    return method.invoke(real, arguments);
                });
        };
        HistoryStore store = fixture.opened();

        store.close();

        assertThat(lines()).containsExactly("close failed: 0");
    }

    @Test
    void anyOtherFailureInsideAWriteIsAFaultLoggedOnceAndNothingIsKept() throws Exception {
        Fixture fixture = new Fixture(folder);
        AtomicBoolean broken = new AtomicBoolean();
        fixture.opener = (url, properties) -> {
            Connection real = DriverManager.getConnection(url, properties);
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                    if (broken.get() && "prepareStatement".equals(method.getName())
                            && arguments[0].toString().contains("INSERT INTO stream")) {
                        throw new IllegalStateException("Invented Room");
                    }
                    return method.invoke(real, arguments);
                });
        };
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
            broken.set(true);
            for (int attempt = 0; attempt < 2; attempt++) {
                assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.room(1, "a")))
                    .isInstanceOfSatisfying(StoreException.class,
                        failure -> assertThat(failure.trouble()).isEqualTo(Trouble.FAULT));
            }
            broken.set(false);

            assertThat(fixture.query("SELECT count(*) FROM event")).isEqualTo("0");
            assertThat(lines()).hasSize(1).first().asString().contains("fault", "IllegalStateException")
                .doesNotContain("Invented");
        }
    }

    @Test
    void aStopThatCannotWriteIsLoggedAndKeepsWhatIsHeld() throws Exception {
        Fixture fixture = new Fixture(folder);
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.fading(3, "Invented Song", "ramp-1"));
        fixture.state(store, Fixture.SONOS, 3, LOUNGE, Fixture.fading(2, "Invented Song", "ramp-1"));
        fixture.free.set(0);
        store.close();

        assertThat(fixture.query("SELECT seq FROM held")).isEqualTo("3");
        assertThat(lines()).containsExactly("history store: disk-low (under the free-space floor)");
    }

    private static List<String> reasonsOf(HistoryStore store, String service) throws StoreException {
        return store.gaps().stream().filter(gap -> service.equals(gap.service())).map(Gap::reason).toList();
    }

    @Test
    void onlyTheServiceWhoseOwnWriteFailedBlamesTheDisk() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1);
            fixture.free.set(0);
            assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.room(1, "a")))
                .isInstanceOf(StoreException.class);
            assertThatThrownBy(() -> store.disconnected(Fixture.HUE)).isInstanceOf(StoreException.class);
            fixture.free.set(1_000);
            store.paused(Fixture.SONOS);
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 50);
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 50);

            assertThat(reasonsOf(store, Fixture.SONOS)).containsExactly("first", "disk");
            assertThat(reasonsOf(store, Fixture.HUE)).containsExactly("first", "too-far-behind");
        }
    }

    @Test
    void aHeartbeatDoesNotWipeTheDiskFromAServiceThatLostAnEventByIt() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
            fixture.free.set(0);
            assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.room(1, "a")))
                .isInstanceOf(StoreException.class);
            fixture.free.set(1_000);
            fixture.advance(Duration.ofMinutes(2));
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 50);

            assertThat(reasonsOf(store, Fixture.SONOS)).containsExactly("first", "disk");
        }
    }

    @Test
    void aHeartbeatShowsThatAStoreThatCouldNotWriteFromItsStartCostAServiceNothing() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        }
        fixture.free.set(0);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.DISK_LOW);
            fixture.free.set(1_000);
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 50);

            assertThat(reasonsOf(store, Fixture.SONOS)).containsExactly("first", "too-far-behind");
        }
    }

    /** A service that lost something has not shown it lost nothing, whatever the refusal was. */
    @Test
    void aHeartbeatAfterALostSnapshotLeavesTheStartsTroubleToBlame() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        }
        fixture.free.set(0);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.DISK_LOW);
            fixture.free.set(1_000);
            ConnectionOpener working = fixture.opener;
            fixture.opener = (url, properties) -> {
                throw new SQLException("broken");
            };
            assertThatThrownBy(() -> fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 20))
                .isInstanceOfSatisfying(StoreException.class, failure -> refused(failure, Trouble.FAULT));
            fixture.opener = working;
            store.heartbeat(Fixture.SONOS, fixture.clock.instant());
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 50);

            assertThat(reasonsOf(store, Fixture.SONOS)).containsExactly("first", "disk");
        }
    }

    @Test
    void anAppThatStartsWithTheDiskLowBlamesItForTheFirstGapOfEachStream() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        }
        fixture.free.set(0);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.DISK_LOW);
            fixture.free.set(1_000);
            store.probe();
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 50);
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 80);

            assertThat(reasonsOf(store, Fixture.SONOS)).containsExactly("first", "disk", "too-far-behind");
        }
    }

    @Test
    void troubleEndsOnlyWhenTheWriteThatFailedHasWorked() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
            fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1);
            fixture.free.set(0);
            assertThatThrownBy(() -> fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.room(1, "a")))
                .isInstanceOf(StoreException.class);
            fixture.free.set(1_000);
            store.probe();
            fixture.state(store, Fixture.HUE, 2, LOUNGE, Fixture.room(1, "a"));
            assertThat(lines()).containsExactly("history store: disk-low (under the free-space floor)");

            fixture.state(store, Fixture.SONOS, 2, LOUNGE, Fixture.room(1, "a"));
            assertThat(lines()).last().isEqualTo("history store: disk-low has ended");
        }
    }
}
