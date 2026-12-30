package org.gregochr.home.history.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The queries, run on a read-only connection. */
final class Reader {

    private Reader() {
    }

    static List<StoredEvent> events(Connection connection, long afterId, int limit) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT id, service, type, epoch, seq, ts, resource, received, origin, found, skipped,
                    thinned, data FROM event WHERE id > ? ORDER BY id LIMIT ?""")) {
            select.setLong(1, afterId);
            select.setInt(2, limit);
            try (ResultSet row = select.executeQuery()) {
                List<StoredEvent> events = new ArrayList<>();
                while (row.next()) {
                    EventHeader header = new EventHeader(row.getString(2), row.getString(3), row.getString(4),
                        row.getLong(5), Instant.parse(row.getString(6)), row.getString(7),
                        row.getString(4) + "-" + row.getLong(5));
                    events.add(new StoredEvent(row.getLong(1), header, row.getString(8), row.getString(9),
                        row.getString(10), row.getLong(11), row.getLong(12), row.getString(13)));
                }
                return events;
            }
        }
    }

    static List<Gap> gaps(Connection connection) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                    """
                    SELECT service, from_ts, to_ts, reason, resumed_ts FROM gap ORDER BY id""");
                ResultSet row = select.executeQuery()) {
            List<Gap> gaps = new ArrayList<>();
            while (row.next()) {
                gaps.add(new Gap(row.getString(1), row.getString(2), row.getString(3), row.getString(4),
                    row.getString(5)));
            }
            return gaps;
        }
    }

    static List<Followed> streams(Connection connection) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                    "SELECT service, epoch, seq, last_heard, connected FROM stream ORDER BY service");
                ResultSet row = select.executeQuery()) {
            List<Followed> streams = new ArrayList<>();
            while (row.next()) {
                streams.add(new Followed(row.getString(1), row.getString(2), row.getLong(3), row.getString(4),
                    row.getInt(5) == 1));
            }
            return streams;
        }
    }
}
