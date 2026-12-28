package org.gregochr.home.history.store;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Properties;
import java.util.Set;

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
    private static final Duration AGAIN = Duration.ofMillis(100);
    private static final int SQLITE_FULL = 13;
    private static final int SQLITE_READONLY = 8;
    /** The other result codes that trying again later can cure: see docs/STEP-13.md section 4. */
    private static final Set<Integer> CURABLE = Set.of(3, 5, 6, 7, SQLITE_READONLY, 10, 14, 15);

    private final StoreSettings settings;
    private Connection writing;
    private volatile Trouble fatal;

    Database(StoreSettings settings) {
        this.settings = settings;
    }

    /** Runs work in one transaction: all of it is kept, or none. */
    <T> T write(Work<T> work) throws StoreException {
        refuseFatal();
        long free = settings.freeBytes().getAsLong();
        if (free < 0) {
            throw new StoreException(Trouble.CANNOT_WRITE, "the folder cannot be asked for its free space");
        }
        if (free < settings.minFreeBytes()) {
            throw new StoreException(Trouble.DISK_LOW, "under the free-space floor");
        }
        boolean committed = false;
        try {
            Connection connection = writer();
            connection.setAutoCommit(false);
            T result = work.run(connection);
            connection.commit();
            connection.setAutoCommit(true);
            committed = true;
            return result;
        } catch (SQLException e) {
            throw failure(e);
        } finally {
            // whatever was thrown, half a transaction must not wait for the next commit
            if (!committed) {
                close();
            }
        }
    }

    /**
     * Runs work on a read-only connection of its own, in one transaction, interrupted after 5 s. The file is looked
     * at first, on that connection, as no writing one may ever have opened it.
     */
    <T> T read(Work<T> work) throws StoreException {
        refuseFatal();
        try (Connection connection = settings.connections().open(url(), readOnly());
                Statement interrupter = connection.createStatement()) {
            connection.setAutoCommit(false);
            Schema.look(connection);
            return limited(connection, new Interrupt(interrupter), work);
        } catch (StoreException e) {
            remember(e.trouble());
            throw e;
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    private <T> T limited(Connection connection, Interrupt interrupt, Work<T> work)
            throws SQLException, StoreException {
        // again and again: an interrupt between two statements stops neither
        ScheduledHandle handle = settings.scheduler().scheduleAtFixedRate(interrupt, READ_LIMIT, AGAIN);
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
        if (Files.exists(settings.file())) {
            lookFirst();
        } else {
            create();
        }
        Properties properties = new Properties();
        properties.setProperty("transaction_mode", "IMMEDIATE");
        Connection connection = settings.connections().open(url(), properties);
        boolean ready = false;
        try {
            Schema.prepare(connection);
            ready = true;
        } catch (StoreException e) {
            remember(e.trouble());
            throw e;
        } finally {
            if (!ready) {
                closeQuietly(connection);
            }
        }
        writing = connection;
        return connection;
    }

    /**
     * Looks at a file that is there with a connection that cannot change it, so that one that is not ours, or too
     * new, is left exactly as it was, a left-over write-ahead log included. A journal left by a kill in the middle of
     * a change cannot be played back by such a connection: then the file's own header says whether to go on to the
     * writing one, which plays it back and looks again.
     */
    private void lookFirst() throws SQLException, StoreException {
        try (Connection connection = settings.connections().open(url(), readOnly())) {
            Schema.look(connection);
        } catch (StoreException e) {
            remember(e.trouble());
            throw e;
        } catch (SQLException e) {
            Path journal = settings.file().resolveSibling(settings.file().getFileName() + "-journal");
            if ((e.getErrorCode() & 0xff) != SQLITE_READONLY || !Files.exists(journal)) {
                throw e;
            }
            if (!Header.mayBeOurs(settings.file())) {
                remember(Trouble.BAD_FILE);
                throw new StoreException(Trouble.BAD_FILE, "not a history database");
            }
        }
    }

    /**
     * Creates the file for its owner to write and its group to read, before SQLite would with the process's own
     * default; SQLite gives its write-ahead log the same.
     */
    private void create() throws StoreException {
        Path file = settings.file();
        try {
            if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Set<PosixFilePermission> permissions = PosixFilePermissions.fromString("rw-r-----");
                Files.createFile(file, PosixFilePermissions.asFileAttribute(permissions));
                // the umask may have taken some away
                Files.setPosixFilePermissions(file, permissions);
            } else {
                Files.createFile(file);
            }
        } catch (IOException e) {
            throw new StoreException(Trouble.CANNOT_WRITE, "creating the file: " + e.getClass().getSimpleName());
        }
    }

    private static Properties readOnly() {
        Properties properties = new Properties();
        properties.setProperty("open_mode", "1");
        properties.setProperty("busy_timeout", "5000");
        return properties;
    }

    private void remember(Trouble trouble) {
        if (trouble.permanent()) {
            fatal = trouble;
        }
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
        Trouble trouble = CURABLE.contains(code) ? Trouble.CANNOT_WRITE : Trouble.FAULT;
        if (code == SQLITE_FULL) {
            trouble = Trouble.DISK_LOW;
        }
        if (code == SQLITE_CORRUPT || code == SQLITE_NOTADB) {
            trouble = Trouble.BAD_FILE;
        }
        remember(trouble);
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
