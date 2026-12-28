package org.gregochr.home.history.store;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The rows, read and written inside the caller's transaction. */
final class Writer {

    /** What is kept of a resource: see {@link Members}; and the last stored state of it. */
    record Latest(long eventId, String reported, String pending, String unseen, Long mark, String epoch,
            boolean ramping) {

        Latest pointingAt(long id) {
            return new Latest(id, reported, pending, unseen, mark, epoch, ramping);
        }

        @Override
        public String toString() {
            return "Latest[eventId=" + eventId + ", epoch=" + epoch + "]";
        }
    }

    /** A stored state's data and time. */
    record Stored(String data, String ts) {

        @Override
        public String toString() {
            return "Stored[ts=" + ts + "]";
        }
    }

    /** A thinned state waiting to be stored, with how many were left out before it. */
    record Held(EventHeader header, String received, long skipped, long thinned, String data) {

        @Override
        public String toString() {
            return "Held[header=" + header + ", skipped=" + skipped + ", thinned=" + thinned + "]";
        }
    }

    /** What is stored of one event beyond its header and data. */
    record Row(String received, String origin, String notBefore, String found, long skipped, long thinned) {
    }

    /** The first gap of a service after the one with this number; the index {@code gap_order} serves it. */
    static final String GAP_AFTER = "SELECT from_ts FROM gap WHERE service = ? AND id > ? ORDER BY id LIMIT 1";

    /** The number of a service's newest gap. */
    static final String NEWEST_GAP = "SELECT coalesce(max(id), 0) FROM gap WHERE service = ?";

    private final Connection connection;

    Writer(Connection connection) {
        this.connection = connection;
    }

    /** Stores one event, unless it is there already; returns its number, or 0 if it was. */
    long insert(EventHeader header, Row row, String data) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO event (service, epoch, seq, ts, received, type, resource, origin, not_before, found,
                    skipped, thinned, data) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (service, epoch, seq, resource, type) DO NOTHING RETURNING id""")) {
            insert.setString(1, header.service());
            insert.setString(2, header.epoch());
            insert.setLong(3, header.seq());
            insert.setString(4, Times.text(header.ts()));
            insert.setString(5, row.received());
            insert.setString(6, header.type());
            insert.setString(7, header.resource() == null ? "" : header.resource());
            insert.setString(8, row.origin());
            insert.setString(9, row.notBefore());
            insert.setString(10, row.found());
            insert.setLong(11, row.skipped());
            insert.setLong(12, row.thinned());
            insert.setString(13, data);
            try (ResultSet id = insert.executeQuery()) {
                return id.next() ? id.getLong(1) : 0;
            }
        }
    }

    Latest latest(String service, String resource) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT event_id, reported, pending, unseen, mark, epoch, ramping FROM latest
                    WHERE service = ? AND resource = ?""")) {
            select.setString(1, service);
            select.setString(2, resource);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    return null;
                }
                // wasNull speaks of the column read last, so it is asked at once
                long read = row.getLong(5);
                Long mark = row.wasNull() ? null : read;
                return new Latest(row.getLong(1), row.getString(2), row.getString(3), row.getString(4), mark,
                    row.getString(6), row.getBoolean(7));
            }
        }
    }

    /** Saves what is kept of a resource; never without a stored state to point at. */
    void latest(String service, String resource, Latest latest) throws SQLException {
        if (latest.eventId() == 0) {
            return;
        }
        try (PreparedStatement upsert = connection.prepareStatement("""
                INSERT INTO latest (service, resource, event_id, reported, pending, unseen, mark, epoch, ramping)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (service, resource) DO UPDATE SET event_id = excluded.event_id,
                    reported = excluded.reported, pending = excluded.pending, unseen = excluded.unseen,
                    mark = excluded.mark, epoch = excluded.epoch, ramping = excluded.ramping""")) {
            upsert.setString(1, service);
            upsert.setString(2, resource);
            upsert.setLong(3, latest.eventId());
            upsert.setString(4, latest.reported());
            upsert.setString(5, latest.pending());
            upsert.setString(6, latest.unseen());
            upsert.setObject(7, latest.mark());
            upsert.setString(8, latest.epoch());
            upsert.setInt(9, latest.ramping() ? 1 : 0);
            upsert.executeUpdate();
        }
    }

    /** Whether a ramp was at work on any resource of the service when it last reported in this run. */
    boolean ramping(String service, String epoch) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT count(*) FROM latest WHERE service = ? AND epoch = ? AND ramping = 1")) {
            select.setString(1, service);
            select.setString(2, epoch);
            try (ResultSet row = select.executeQuery()) {
                row.next();
                return row.getInt(1) > 0;
            }
        }
    }

    /** The stored state with this number; {@code latest} only names rows that are there. */
    Stored stored(long eventId) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT data, ts FROM event WHERE id = ?")) {
            select.setLong(1, eventId);
            try (ResultSet row = select.executeQuery()) {
                row.next();
                return new Stored(row.getString(1), row.getString(2));
            }
        }
    }

    Held held(String service, String resource) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("""
                SELECT epoch, seq, ts, received, skipped, thinned, data FROM held
                    WHERE service = ? AND resource = ?""")) {
            select.setString(1, service);
            select.setString(2, resource);
            try (ResultSet row = select.executeQuery()) {
                if (!row.next()) {
                    return null;
                }
                EventHeader header = new EventHeader(service, "state", row.getString(1), row.getLong(2),
                    Instant.parse(row.getString(3)), resource, row.getString(1) + "-" + row.getLong(2));
                return new Held(header, row.getString(4), row.getLong(5), row.getLong(6), row.getString(7));
            }
        }
    }

    void hold(Held held) throws SQLException {
        try (PreparedStatement replace = connection.prepareStatement("""
                INSERT OR REPLACE INTO held (service, resource, epoch, seq, ts, received, skipped, thinned, data)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""")) {
            replace.setString(1, held.header().service());
            replace.setString(2, held.header().resource());
            replace.setString(3, held.header().epoch());
            replace.setLong(4, held.header().seq());
            replace.setString(5, Times.text(held.header().ts()));
            replace.setString(6, held.received());
            replace.setLong(7, held.skipped());
            replace.setLong(8, held.thinned());
            replace.setString(9, held.data());
            replace.executeUpdate();
        }
    }

    void release(String service, String resource) throws SQLException {
        try (PreparedStatement delete = connection.prepareStatement(
                "DELETE FROM held WHERE service = ? AND resource = ?")) {
            delete.setString(1, service);
            delete.setString(2, resource);
            delete.executeUpdate();
        }
    }

    /** Stores the held-back state of one resource, if there is one, and makes it the last stored. */
    void flush(String service, String resource) throws SQLException {
        Held held = held(service, resource);
        if (held == null) {
            return;
        }
        long id = insert(held.header(),
            new Row(held.received(), "live", null, null, held.skipped(), held.thinned()), held.data());
        // a state is only held back for a resource with a last one, and at a position not yet stored
        latest(service, resource, latest(service, resource).pointingAt(id));
        release(service, resource);
    }

    /** Stores every held-back state of a service. */
    void flush(String service) throws SQLException {
        for (String resource : heldResources(service)) {
            flush(service, resource);
        }
    }

    /**
     * Stores what has been held back since before {@code oldest}, or since after {@code now}, which a clock that has
     * stepped back would leave.
     */
    void flushStale(String service, String oldest, String now) throws SQLException {
        for (String resource : heldResources(service)) {
            String since = held(service, resource).received();
            if (since.compareTo(oldest) < 0 || since.compareTo(now) > 0) {
                flush(service, resource);
            }
        }
    }

    private List<String> heldResources(String service) throws SQLException {
        List<String> resources = new ArrayList<>();
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT resource FROM held WHERE service = ? ORDER BY seq")) {
            select.setString(1, service);
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    resources.add(rows.getString(1));
                }
            }
        }
        return resources;
    }

    Followed stream(String service) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(
                "SELECT epoch, seq, last_heard, connected FROM stream WHERE service = ?")) {
            select.setString(1, service);
            try (ResultSet row = select.executeQuery()) {
                return row.next()
                    ? new Followed(service, row.getString(1), row.getLong(2), row.getString(3), row.getInt(4) == 1)
                    : null;
            }
        }
    }

    void stream(Followed followed) throws SQLException {
        try (PreparedStatement upsert = connection.prepareStatement("""
                INSERT INTO stream (service, epoch, seq, last_heard, connected) VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (service) DO UPDATE SET epoch = excluded.epoch, seq = excluded.seq,
                    last_heard = excluded.last_heard, connected = excluded.connected""")) {
            upsert.setString(1, followed.service());
            upsert.setString(2, followed.epoch());
            upsert.setLong(3, followed.seq());
            upsert.setString(4, followed.lastHeard());
            upsert.setInt(5, followed.connected() ? 1 : 0);
            upsert.executeUpdate();
        }
    }

    void gap(Gap gap) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO gap (service, from_ts, to_ts, reason) VALUES (?, ?, ?, ?)")) {
            insert.setString(1, gap.service());
            insert.setString(2, gap.from());
            insert.setString(3, gap.to());
            insert.setString(4, gap.reason());
            insert.executeUpdate();
        }
    }

    /** The start of the first gap after a numbered one, or null: a value known until then was surely true. */
    String firstGapAfter(String service, long gap) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(GAP_AFTER)) {
            select.setString(1, service);
            select.setLong(2, gap);
            try (ResultSet row = select.executeQuery()) {
                return row.next() ? row.getString(1) : null;
            }
        }
    }

    long newestGap(String service) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement(NEWEST_GAP)) {
            select.setString(1, service);
            try (ResultSet row = select.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        }
    }

    void probe(String time) throws SQLException {
        try (PreparedStatement update = connection.prepareStatement("UPDATE schema_meta SET probed = ?")) {
            update.setString(1, time);
            update.executeUpdate();
        }
    }
}
