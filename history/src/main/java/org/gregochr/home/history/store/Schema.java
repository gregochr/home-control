package org.gregochr.home.history.store;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * The numbered schema steps. Each runs with its {@code PRAGMA user_version} in one transaction, only adds, and
 * records in {@code schema_meta} the oldest schema version whose app may still write. A file is looked at before
 * anything in it is changed, so one that is not ours, or too new, is left alone.
 */
final class Schema {

    /** The newest version this app knows. */
    static final int LATEST = 1;

    /** "HCHI": marks the file as the history's own. */
    static final int APPLICATION_ID = 0x48434849;

    private Schema() {
    }

    /**
     * Refuses a file that is not ours or too new to write. It only reads, so it can be asked of a read-only
     * connection.
     *
     * @param connection a connection in auto-commit
     * @throws StoreException if the file is not ours, or too new to write
     * @throws SQLException if the database fails
     */
    static void look(Connection connection) throws SQLException, StoreException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 5000");
            int application = number(statement.executeQuery("PRAGMA application_id"));
            int version = number(statement.executeQuery("PRAGMA user_version"));
            int tables = number(statement.executeQuery("SELECT count(*) FROM sqlite_master"));
            boolean empty = application == 0 && version == 0 && tables == 0;
            if (!empty && application != APPLICATION_ID) {
                throw new StoreException(Trouble.BAD_FILE, "not a history database");
            }
            if (version > LATEST
                    && number(statement.executeQuery("SELECT oldest_writer FROM schema_meta")) > LATEST) {
                throw new StoreException(Trouble.SCHEMA_NEWER, "schema " + version);
            }
        }
    }

    /**
     * Brings the file up to this app's schema and sets how it is written.
     *
     * @param connection a connection in auto-commit
     * @throws StoreException if the file is not ours, too new to write, or will not take the write-ahead log
     * @throws SQLException if the database fails
     */
    static void prepare(Connection connection) throws SQLException, StoreException {
        look(connection);
        try (Statement statement = connection.createStatement()) {
            try (ResultSet mode = statement.executeQuery("PRAGMA journal_mode = WAL")) {
                mode.next();
                if (!"wal".equalsIgnoreCase(mode.getString(1))) {
                    throw new StoreException(Trouble.FAULT, "no write-ahead log");
                }
            }
            statement.execute("PRAGMA synchronous = FULL");
            statement.execute("PRAGMA journal_size_limit = 67108864");
        }
        migrate(connection);
    }

    private static void migrate(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            if (number(statement.executeQuery("PRAGMA user_version")) < 1) {
                first(statement);
            }
            connection.commit();
        }
        connection.setAutoCommit(true);
    }

    private static void first(Statement statement) throws SQLException {
        statement.execute("""
            CREATE TABLE event (id INTEGER PRIMARY KEY, service TEXT NOT NULL, epoch TEXT NOT NULL,
                seq INTEGER NOT NULL, ts TEXT NOT NULL, received TEXT NOT NULL, type TEXT NOT NULL,
                resource TEXT NOT NULL DEFAULT '', origin TEXT NOT NULL, not_before TEXT, skipped INTEGER NOT NULL,
                thinned INTEGER NOT NULL, data TEXT NOT NULL, found TEXT,
                UNIQUE (service, epoch, seq, resource, type))""");
        statement.execute("""
            CREATE TABLE latest (service TEXT NOT NULL, resource TEXT NOT NULL, event_id INTEGER NOT NULL,
                reported TEXT NOT NULL, known TEXT NOT NULL, unseen TEXT NOT NULL, previous_at TEXT,
                epoch TEXT NOT NULL, reported_at TEXT NOT NULL, ramping INTEGER NOT NULL,
                settles_at TEXT, settled INTEGER NOT NULL,
                PRIMARY KEY (service, resource))""");
        statement.execute("""
            CREATE TABLE stream (service TEXT PRIMARY KEY, epoch TEXT NOT NULL, seq INTEGER NOT NULL,
                last_heard TEXT NOT NULL, connected INTEGER NOT NULL)""");
        statement.execute("""
            CREATE TABLE gap (id INTEGER PRIMARY KEY, service TEXT NOT NULL, from_ts TEXT NOT NULL,
                to_ts TEXT NOT NULL, reason TEXT NOT NULL)""");
        statement.execute("""
            CREATE TABLE held (service TEXT NOT NULL, resource TEXT NOT NULL, epoch TEXT NOT NULL,
                seq INTEGER NOT NULL, ts TEXT NOT NULL, received TEXT NOT NULL, skipped INTEGER NOT NULL,
                thinned INTEGER NOT NULL, data TEXT NOT NULL, PRIMARY KEY (service, resource))""");
        statement.execute("""
            CREATE TABLE schema_meta (id INTEGER PRIMARY KEY CHECK (id = 1), oldest_writer INTEGER NOT NULL,
                probed TEXT)""");
        statement.execute("INSERT INTO schema_meta (id, oldest_writer) VALUES (1, 1)");
        statement.execute("CREATE INDEX event_order ON event (ts, id)");
        statement.execute("CREATE INDEX event_resource ON event (service, resource, ts)");
        statement.execute("""
            CREATE INDEX event_command ON event (json_extract(data, '$.commandId'))
                WHERE type = 'command' AND json_valid(data)""");
        statement.execute("CREATE INDEX gap_from ON gap (service, from_ts)");
        statement.execute("""
            CREATE VIEW command AS SELECT id AS event_id, service, epoch, seq, ts, resource,
                json_extract(data, '$.commandId') AS command_id, json_extract(data, '$.command') AS command,
                json_extract(data, '$.status') AS status, json_extract(data, '$.clientId') AS client_id,
                json_extract(data, '$.enqueuedAt') AS enqueued_at, json_extract(data, '$.startedAt') AS started_at,
                json_extract(data, '$.finishedAt') AS finished_at, json_extract(data, '$.noop') AS noop,
                json_extract(data, '$.intoCommandId') AS into_command_id,
                json_extract(data, '$.problem.type') AS problem,
                json_extract(data, '$.cancelReason') AS cancel_reason,
                json_extract(data, '$.byCommandId') AS by_command_id
                FROM event WHERE type = 'command' AND json_valid(data)""");
        statement.execute("PRAGMA application_id = 1212368969");
        statement.execute("PRAGMA user_version = 1");
    }

    private static int number(ResultSet result) throws SQLException {
        try (result) {
            result.next();
            return result.getInt(1);
        }
    }
}
