package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** How the connections are used: what is remembered, what is closed, and what one read sees. */
class ConnectionCareTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String DATA = Fixture.state("{\"volume\":30}", "null");

    @TempDir
    Path folder;

    private static boolean readOnly(Properties properties) {
        return "1".equals(properties.getProperty("open_mode"));
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static Object pass(Object target, java.lang.reflect.Method method, Object[] arguments)
            throws Throwable {
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static void refuses(HistoryStore store, Trouble trouble) {
        assertThatThrownBy(store::open).isInstanceOfSatisfying(StoreException.class,
            failure -> assertThat(failure.trouble()).isEqualTo(trouble));
    }

    private Fixture withAFile() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, DATA);
        }
        return fixture;
    }

    @Test
    void aFileThatTurnsOutNotOursAtTheWritingConnectionIsClosedAndNeverTriedAgain() throws Exception {
        Fixture fixture = withAFile();
        List<Connection> writing = new ArrayList<>();
        fixture.opener = (url, properties) -> {
            if (!readOnly(properties)) {
                fixture.execute("PRAGMA application_id = 5");
            }
            Connection connection = DriverManager.getConnection(url, properties);
            if (!readOnly(properties)) {
                writing.add(connection);
            }
            return connection;
        };
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.BAD_FILE);
            assertThat(writing).hasSize(1);
            assertThat(writing.getFirst().isClosed()).isTrue();

            fixture.opener = DriverManager::getConnection;
            fixture.execute("PRAGMA application_id = " + Schema.APPLICATION_ID);

            refuses(store, Trouble.BAD_FILE);
        }
    }

    @Test
    void aFileFoundNotOursByTheFirstLookIsNeverTriedAgain() throws Exception {
        Fixture fixture = withAFile();
        fixture.execute("PRAGMA application_id = 5");
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.BAD_FILE);

            fixture.execute("PRAGMA application_id = " + Schema.APPLICATION_ID);

            refuses(store, Trouble.BAD_FILE);
        }
    }

    /** A read-only connection whose first statement fails with this code. */
    private static ConnectionOpener lookFailsWith(int code) {
        return (url, properties) -> {
            Connection real = DriverManager.getConnection(url, properties);
            return proxy(Connection.class, (self, method, arguments) -> {
                if (!"createStatement".equals(method.getName())) {
                    return pass(real, method, arguments);
                }
                return proxy(Statement.class, (statement, called, values) -> {
                    if ("execute".equals(called.getName())) {
                        throw new SQLException("failed", "x", code);
                    }
                    return null;
                });
            });
        };
    }

    private Fixture notADatabase(boolean journal) throws Exception {
        Fixture fixture = new Fixture(folder);
        Files.writeString(fixture.file, "not a database ".repeat(20));
        if (journal) {
            Files.writeString(folder.resolve("history.db-journal"), "left over");
        }
        return fixture;
    }

    @Test
    void anotherErrorOfTheFirstLookIsNotTakenForAKilledChange() throws Exception {
        Fixture fixture = notADatabase(true);
        fixture.opener = lookFailsWith(10);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.CANNOT_WRITE);
        }
    }

    @Test
    void aReadOnlyErrorWithoutAJournalIsNotTakenForAKilledChange() throws Exception {
        Fixture fixture = notADatabase(false);
        fixture.opener = lookFailsWith(8);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.CANNOT_WRITE);
        }
    }

    @Test
    void aForeignFileWithAJournalIsRefusedForGood() throws Exception {
        Fixture fixture = notADatabase(true);
        fixture.opener = lookFailsWith(8);
        try (HistoryStore store = fixture.store()) {
            refuses(store, Trouble.BAD_FILE);
            fixture.opener = DriverManager::getConnection;
            Files.delete(fixture.file);
            Files.delete(folder.resolve("history.db-journal"));

            refuses(store, Trouble.BAD_FILE);
        }
    }

    @Test
    void aReadSeesOneMomentOfTheFile() throws Exception {
        Fixture fixture = new Fixture(folder);
        AtomicBoolean armed = new AtomicBoolean();
        List<HistoryStore> stores = new ArrayList<>();
        fixture.opener = (url, properties) -> {
            Connection real = DriverManager.getConnection(url, properties);
            return proxy(Connection.class, (self, method, arguments) -> {
                if ("prepareStatement".equals(method.getName()) && armed.getAndSet(false)) {
                    // written between the look at the file and the read itself
                    fixture.state(stores.getFirst(), Fixture.SONOS, 2, LOUNGE, DATA);
                }
                return pass(real, method, arguments);
            });
        };
        try (HistoryStore store = fixture.opened()) {
            stores.add(store);
            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 1, LOUNGE, DATA);
            armed.set(true);

            assertThat(store.events(0, 10)).hasSize(1);
            assertThat(store.events(0, 10)).hasSize(2);
        }
    }

    @Test
    void aLimitThatRunsLateDoesNotReachAReadThatIsOver() throws Exception {
        Fixture fixture = withAFile();
        List<Runnable> limits = new ArrayList<>();
        AtomicInteger cancels = new AtomicInteger();
        Scheduler scheduler = new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                return fixture.scheduler.schedule(task, delay);
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                limits.add(task);
                return fixture.scheduler.scheduleAtFixedRate(task, initialDelay, period);
            }
        };
        ConnectionOpener counting = (url, properties) -> {
            Connection real = DriverManager.getConnection(url, properties);
            return proxy(Connection.class, (self, method, arguments) -> {
                Object result = pass(real, method, arguments);
                if (!"createStatement".equals(method.getName())) {
                    return result;
                }
                return proxy(Statement.class, (statement, called, values) -> {
                    if ("cancel".equals(called.getName())) {
                        cancels.incrementAndGet();
                    }
                    return pass(result, called, values);
                });
            });
        };
        try (HistoryStore store = new HistoryStore(new StoreSettings(fixture.file, 1_000L, fixture.free::get,
                fixture.clock, fixture.clock.ticker(), scheduler, counting))) {
            store.events(0, 10);
            limits.forEach(Runnable::run);

            assertThat(limits).hasSize(1);
            assertThat(cancels).hasValue(0);
        }
    }

    @Test
    void aFileAtThisAppsOwnVersionIsNotJudgedByTheOldestWriter() throws Exception {
        Fixture fixture = withAFile();
        fixture.execute("UPDATE schema_meta SET oldest_writer = " + (Schema.LATEST + 1));

        try (HistoryStore store = fixture.opened()) {
            assertThat(store.events(0, 10)).hasSize(1);
        }
    }
}
