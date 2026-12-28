package org.gregochr.home.history.store;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Properties;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The connections: one for writing, used by one thread at a time (the caller's lock), and a new read-only one for
 * each read. A file found bad or too new is never opened again. The file is never deleted or replaced.
 */
final class Database {

    /** Work done in one transaction. */
    @FunctionalInterface
    interface Work<T> {
        T run(Connection connection) throws SQLException;
    }

    private static final Logger LOG = LoggerFactory.getLogger(Database.class);
    private static final int SQLITE_CORRUPT = 11;
    private static final int SQLITE_NOTADB = 26;
    private static final Duration READ_LIMIT = Duration.ofSeconds(5);

    private final StoreSettings settings;
    private Connection writing;
    private volatile Trouble fatal;

    Database(StoreSettings settings) {
        this.settings = settings;
    }

    /** Runs work in one transaction: all of it is kept, or none. */
    <T> T write(Work<T> work) throws StoreException {
        refuseFatal();
        if (settings.freeBytes().getAsLong() < settings.minFreeBytes()) {
            throw new StoreException(Trouble.DISK_LOW, "under the free-space floor");
        }
        try {
            Connection connection = writer();
            connection.setAutoCommit(false);
            T result = work.run(connection);
            connection.commit();
            connection.setAutoCommit(true);
            return result;
        } catch (SQLException e) {
            close();
            throw failure(e);
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    /** Runs work on a read-only connection of its own, in one transaction, interrupted after 5 s. */
    <T> T read(Work<T> work) throws StoreException {
        refuseFatal();
        Properties properties = new Properties();
        properties.setProperty("open_mode", "1");
        properties.setProperty("busy_timeout", "5000");
        try (Connection connection = settings.connections().open(url(), properties);
                Statement interrupter = connection.createStatement()) {
            connection.setAutoCommit(false);
            return limited(connection, new Interrupt(interrupter), work);
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    private <T> T limited(Connection connection, Interrupt interrupt, Work<T> work)
            throws SQLException, StoreException {
        ScheduledHandle handle = settings.scheduler().schedule(interrupt, READ_LIMIT);
        try {
            T result = work.run(connection);
            interrupt.check();
            return result;
        } catch (SQLException e) {
            interrupt.check();
            throw e;
        } finally {
            handle.cancel();
            interrupt.finished();
        }
    }

    /** Interrupts the read's connection, unless the read is over. */
    static final class Interrupt implements Runnable {
        private final Statement statement;
        private boolean done;
        private boolean fired;

        Interrupt(Statement statement) {
            this.statement = statement;
        }

        @Override
        public synchronized void run() {
            if (done) {
                return;
            }
            fired = true;
            try {
                statement.cancel();
            } catch (SQLException e) {
                // the read still fails: check() sees that the limit passed
            }
        }

        synchronized void check() throws StoreException {
            if (fired) {
                throw new StoreException(Trouble.READ_TOO_SLOW, "over 5 s");
            }
        }

        synchronized void finished() {
            done = true;
        }
    }

    private Connection writer() throws SQLException, StoreException {
        if (writing != null) {
            return writing;
        }
        Properties properties = new Properties();
        properties.setProperty("transaction_mode", "IMMEDIATE");
        Connection connection = settings.connections().open(url(), properties);
        boolean ready = false;
        try {
            Schema.prepare(connection);
            ready = true;
        } catch (StoreException e) {
            fatal = e.trouble();
            throw e;
        } finally {
            if (!ready) {
                closeQuietly(connection);
            }
        }
        writing = connection;
        return connection;
    }

    /** Closes the writing connection; an open transaction is rolled back. */
    void close() {
        if (writing != null) {
            closeQuietly(writing);
            writing = null;
        }
    }

    private String url() {
        return "jdbc:sqlite:" + settings.file().toAbsolutePath();
    }

    private void refuseFatal() throws StoreException {
        if (fatal != null) {
            throw new StoreException(fatal, "stopped");
        }
    }

    private StoreException failure(SQLException e) {
        int code = e.getErrorCode() & 0xff;
        Trouble trouble = code == SQLITE_CORRUPT || code == SQLITE_NOTADB ? Trouble.BAD_FILE : Trouble.DISK_LOW;
        if (trouble.permanent()) {
            fatal = trouble;
        }
        return new StoreException(trouble, e.getClass().getSimpleName() + " " + code);
    }

    private static void closeQuietly(Connection connection) {
        try {
            connection.close();
        } catch (SQLException e) {
            // nothing to do: the next write opens another
            LOG.debug("close failed: {}", e.getErrorCode());
        }
    }
}
