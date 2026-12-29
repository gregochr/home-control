package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

/** How the file and its connections are handled: which errors can heal, what a failure or a look leaves, stopping. */
class FileCareTest {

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

    private static void refuses(HistoryStore store, Trouble trouble) {
        assertThatThrownBy(store::open).isInstanceOfSatisfying(StoreException.class,
            failure -> assertThat(failure.trouble()).isEqualTo(trouble));
    }

    @ParameterizedTest
    @CsvSource({"3,cannot-write", "5,cannot-write", "6,cannot-write", "7,cannot-write", "8,cannot-write",
        "10,cannot-write", "14,cannot-write", "15,cannot-write", "266,cannot-write", "13,disk-low", "269,disk-low",
        "11,bad-file", "26,bad-file", "0,fault", "1,fault", "19,fault", "21,fault"})
    void onlyAFullDiskIsCalledADiskTrouble(int code, String trouble) throws Exception {
        Fixture fixture = new Fixture(folder);
        Database database = bare(fixture);
        Database.Work<Void> failing = connection -> {
            throw new SQLException("page 7", "XX", code);
        };

        assertThatThrownBy(() -> database.write(failing)).isInstanceOfSatisfying(StoreException.class,
            failure -> assertThat(failure.trouble().wire()).isEqualTo(trouble));
    }

    @Test
    void aMissingTableIsAFaultAndNeitherOfTheOthers() throws Exception {
        Fixture fixture = new Fixture(folder);
        Database database = bare(fixture);
        Database.Work<Void> missing = connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SELECT 1 FROM no_such_table");
                return null;
            }
        };

        assertThatThrownBy(() -> database.write(missing)).isInstanceOfSatisfying(StoreException.class,
            failure -> assertThat(failure.trouble()).isEqualTo(Trouble.FAULT));
        database.close();
    }

    @Test
    void aFaultInOneReadDoesNotStopTheWriter() throws Exception {
        Fixture fixture = new Fixture(folder);
        Database database = bare(fixture);
        database.write(connection -> null);
        Database.Work<Void> broken = connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("not sql");
                return null;
            }
        };

        assertThatThrownBy(() -> database.read(broken)).isInstanceOfSatisfying(StoreException.class,
            failure -> assertThat(failure.trouble().wire()).isEqualTo("fault"));
        assertThat(database.<String>write(connection -> "written")).isEqualTo("written");
    }

    private static Database bare(Fixture fixture) {
        return new Database(new StoreSettings(fixture.file, 0, fixture.free::get, fixture.clock,
            fixture.clock.ticker(), fixture.scheduler, fixture.opener));
    }

    @Test
    void anErrorInAWriteLeavesNothingForTheNextCommit() throws Exception {
        Fixture fixture = new Fixture(folder);
        Database database = bare(fixture);
        Database.Work<Void> half = connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.execute("UPDATE schema_meta SET probed = 'half'");
            }
            throw new LinkageError("invented");
        };

        assertThatThrownBy(() -> database.write(half)).isInstanceOf(LinkageError.class);
        database.write(connection -> null);

        assertThat(fixture.query("SELECT coalesce(probed, 'nothing') FROM schema_meta")).isEqualTo("nothing");
        database.close();
    }

    @Test
    void aClosedStoreRefusesEveryCallAndNeverReopens() throws Exception {
        Fixture fixture = new Fixture(folder);
        List<String> opened = new ArrayList<>();
        fixture.opener = (url, properties) -> {
            opened.add(url);
            return DriverManager.getConnection(url, properties);
        };
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        store.close();
        int connections = opened.size();

        assertThatThrownBy(store::open).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(store::probe).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> store.heartbeat(Fixture.SONOS)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> store.heartbeat(Fixture.SONOS, fixture.clock.instant()))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> store.disconnected(Fixture.SONOS)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> store.events(0, 1)).isInstanceOf(IllegalStateException.class);
        store.close();
        assertThat(opened).hasSize(connections);
        assertThat(logged.list).isEmpty();
    }

    @Test
    void aStopGoesOnToTheOtherServicesWhenOneFails() throws Exception {
        Fixture fixture = new Fixture(folder);
        AtomicBoolean failNextCommit = new AtomicBoolean();
        fixture.opener = (url, properties) -> intercepted(DriverManager.getConnection(url, properties), "commit",
            () -> {
                if (failNextCommit.getAndSet(false)) {
                    throw new SQLException("page 9", "XX", 10);
                }
            });
        HistoryStore store = fixture.opened();
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);
        fixture.snapshot(store, Fixture.HUE, Fixture.EPOCH, 1);
        fixture.advance(Duration.ofSeconds(30));
        store.heartbeat(Fixture.SONOS, fixture.clock.instant());
        store.heartbeat(Fixture.HUE, fixture.clock.instant());
        failNextCommit.set(true);
        store.close();

        assertThat(fixture.query("SELECT connected FROM stream ORDER BY connected")).isEqualTo("0,1");
    }

    /** One step of a connection, to run something before it. */
    @FunctionalInterface
    private interface Before {
        void run() throws SQLException;
    }

    private static Connection intercepted(Connection real, String step, Before before) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
            new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                if (step.equals(method.getName())) {
                    before.run();
                }
                try {
                    return method.invoke(real, arguments);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
    }

    @Test
    void theFileAndItsLogsCanBeReadByTheOwnerAndGroupOnly() throws Exception {
        Fixture fixture = new Fixture(folder);
        assumeThat(fixture.file.getFileSystem().supportedFileAttributeViews()).contains("posix");
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1);

            for (String suffix : List.of("", "-wal", "-shm")) {
                Path file = fixture.file.resolveSibling(fixture.file.getFileName() + suffix);
                assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).as(suffix)
                    .isEqualTo("rw-r-----");
            }
        }
    }

    @Test
    void aFileThatCannotBeCreatedIsATroubleOfWriting() throws Exception {
        Fixture fixture = new Fixture(folder.resolve("no-such-folder"));
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.CANNOT_WRITE);
        }
    }

    @Test
    void lookingAtAForeignFileChangesNeitherItNorItsLeftOverLog() throws Exception {
        Fixture theirs = new Fixture(Files.createTempDirectory(folder, "live"));
        Fixture fixture = new Fixture(Files.createTempDirectory(folder, "left"));
        Path wal = fixture.file.resolveSibling("history.db-wal");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + theirs.file);
                Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode = WAL");
            statement.execute("CREATE TABLE theirs (x)");
            Files.copy(theirs.file, fixture.file);
            Files.copy(theirs.file.resolveSibling("history.db-wal"), wal);
        }
        byte[] database = Files.readAllBytes(fixture.file);
        byte[] log = Files.readAllBytes(wal);

        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.BAD_FILE);
        }

        assertThat(Files.readAllBytes(fixture.file)).isEqualTo(database);
        assertThat(Files.readAllBytes(wal)).isEqualTo(log);
    }

    @Test
    void aFileThatWillNotTakeTheWriteAheadLogIsNotWritten() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opener = (url, properties) -> {
            Connection real = DriverManager.getConnection(url, properties);
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
                    Object result = method.invoke(real, arguments);
                    return result instanceof Statement statement ? staysAsItWas(statement) : result;
                });
        };
        try (HistoryStore store = fixture.store()) {
            assertThatThrownBy(store::open).isInstanceOfSatisfying(StoreException.class,
                failure -> assertThat(failure.trouble().wire()).isEqualTo("fault"));
        }
    }

    private static Statement staysAsItWas(Statement real) {
        return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[] {Statement.class},
            (proxy, method, arguments) -> {
                if (arguments != null && "PRAGMA journal_mode = WAL".equals(arguments[0])) {
                    return method.invoke(real, "PRAGMA journal_mode = DELETE");
                }
                return method.invoke(real, arguments);
            });
    }

    /** 3.53.4 has CVE-2026-119373, -119374, -119379 and -119586; the root pom overrides Spring Boot's version. */
    @Test
    void theDriversSqliteIsOneWithTheFourCvesFixed() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            String[] version = connection.getMetaData().getDatabaseProductVersion().split("\\.");

            assertThat(Integer.parseInt(version[0]) * 1000 + Integer.parseInt(version[1]))
                .isGreaterThanOrEqualTo(3055);
        }
    }
}
