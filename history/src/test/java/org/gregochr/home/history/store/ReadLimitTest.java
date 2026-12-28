package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A read is stopped after 5 s, as a reader left open stops the WAL being emptied. */
class ReadLimitTest {

    private static final String THREE_ROWS = "SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3";

    @TempDir
    Path folder;

    private static Database database(Fixture fixture) {
        return new Database(new StoreSettings(fixture.file, 0, fixture.free::get, fixture.clock,
            fixture.clock.ticker(), fixture.scheduler, fixture.opener));
    }

    private static void slow(StoreException failure) {
        assertThat(failure.trouble()).isEqualTo(Trouble.READ_TOO_SLOW);
    }

    @Test
    void aReadStillRunningAtTheLimitIsInterrupted() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opened().close();
        boolean[] pastInterrupt = new boolean[1];
        Database database = database(fixture);
        Database.Work<Void> reading = connection -> {
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery(THREE_ROWS)) {
                rows.next();
                fixture.scheduler.advance(Duration.ofSeconds(5));
                rows.next();
                pastInterrupt[0] = true;
                return null;
            }
        };

        assertThatThrownBy(() -> database.read(reading))
            .isInstanceOfSatisfying(StoreException.class, ReadLimitTest::slow);
        assertThat(pastInterrupt[0]).isFalse();
    }

    @Test
    void aReadThatIsOverTheLimitBetweenStatementsStillFails() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opened().close();

        Database database = database(fixture);
        Database.Work<Void> reading = connection -> {
            fixture.scheduler.advance(Duration.ofSeconds(5));
            return null;
        };

        assertThatThrownBy(() -> database.read(reading))
            .isInstanceOfSatisfying(StoreException.class, ReadLimitTest::slow);
    }

    @Test
    void aLimitThatFiresAfterTheReadDoesNothing() throws Exception {
        Database.Interrupt interrupt = new Database.Interrupt(broken());
        interrupt.finished();
        interrupt.run();

        interrupt.check();
    }

    @Test
    void aReadThatCannotBeInterruptedStillFails() {
        Database.Interrupt interrupt = new Database.Interrupt(broken());
        interrupt.run();

        assertThatThrownBy(interrupt::check)
            .isInstanceOfSatisfying(StoreException.class, ReadLimitTest::slow);
    }

    /** A statement whose every call fails. */
    private static Statement broken() {
        return (Statement) Proxy.newProxyInstance(Statement.class.getClassLoader(), new Class<?>[] {Statement.class},
            (proxy, method, arguments) -> {
                throw new SQLException("closed");
            });
    }

    @Test
    void aReadWithinTheLimitReturnsAndLeavesNothingScheduled() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opened().close();

        String read = database(fixture).read(connection -> {
            fixture.scheduler.advance(Duration.ofMillis(4_999));
            return "read";
        });

        assertThat(read).isEqualTo("read");
        assertThat(fixture.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aQueryThatStartsAfterTheLimitIsStoppedToo() throws Exception {
        Fixture fixture = new Fixture(folder);
        fixture.opened().close();
        boolean[] pastInterrupt = new boolean[1];
        Database database = database(fixture);
        Database.Work<Void> reading = connection -> {
            fixture.scheduler.advance(Duration.ofSeconds(5));
            try (Statement statement = connection.createStatement();
                    ResultSet rows = statement.executeQuery(THREE_ROWS)) {
                rows.next();
                fixture.scheduler.advance(Duration.ofSeconds(1));
                rows.next();
                pastInterrupt[0] = true;
                return null;
            }
        };

        assertThatThrownBy(() -> database.read(reading))
            .isInstanceOfSatisfying(StoreException.class, ReadLimitTest::slow);
        assertThat(pastInterrupt[0]).isFalse();
        assertThat(fixture.scheduler.pendingTasks()).isZero();
    }
}
