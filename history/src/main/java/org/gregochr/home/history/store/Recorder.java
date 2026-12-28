package org.gregochr.home.history.store;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * What one event or snapshot becomes: stored, held back, or only compared. Everything happens in the caller's
 * transaction and nothing is kept in memory, so a failed transaction leaves no trace.
 */
final class Recorder {

    private static final long THINNING_MILLIS = Duration.ofSeconds(30).toMillis();

    private final Writer writer;
    private final String received;

    Recorder(Writer writer, String received) {
        this.writer = writer;
        this.received = received;
    }

    /** One event after the snapshot. One at or below the saved position is a replay and does nothing. */
    void event(EventHeader header, String data) throws SQLException {
        Followed position = writer.stream(header.service());
        if (position == null || !position.epoch().equals(header.epoch())) {
            throw new IllegalStateException("An event arrived before a snapshot of its epoch");
        }
        if (header.seq() <= position.seq()) {
            return;
        }
        long skipped = header.seq() - position.seq() - 1;
        if ("state".equals(header.type()) && header.resource() != null) {
            state(header, data, skipped);
        } else {
            writer.insert(header, new Writer.Row(received, "live", null, skipped, 0), data);
        }
        writer.stream(new Followed(header.service(), header.epoch(), header.seq(), received, true));
    }

    private void state(EventHeader header, String data, long skipped) throws SQLException {
        String reported = StateJson.reported(data);
        if (reported == null) {
            unreported(header, data, skipped);
            return;
        }
        Writer.Latest latest = writer.latest(header.service(), header.resource());
        if (latest == null || !latest.epoch().equals(header.epoch())) {
            found(header, header.resource(), data, reported, latest, skipped);
        } else {
            live(header, data, reported, latest, skipped);
        }
    }

    /**
     * A state that reports nothing, or cannot be read: stored, and the last stored one for thinning, while the last
     * known {@code reported} stays.
     */
    private void unreported(EventHeader header, String data, long skipped) throws SQLException {
        writer.flush(header.service(), header.resource());
        long id = writer.insert(header, new Writer.Row(received, "live", null, skipped, 0), data);
        Writer.Latest latest = writer.latest(header.service(), header.resource());
        if (latest != null) {
            writer.latest(header.service(), header.resource(),
                new Writer.Latest(id, latest.reported(), latest.epoch(), latest.reportedAt()));
        }
    }

    private void live(EventHeader header, String data, String reported, Writer.Latest latest, long skipped)
            throws SQLException {
        Writer.Stored stored = writer.stored(latest.eventId());
        boolean ramping = StateJson.onlyTheRampMoved(stored.data(), data);
        long leftOut = 0;
        if (ramping) {
            Writer.Held held = writer.held(header.service(), header.resource());
            leftOut = held == null ? 0 : held.thinned() + 1;
            long since = header.ts().toEpochMilli() - Instant.parse(stored.ts()).toEpochMilli();
            // a time that has stepped back is stored, never held
            if (since >= 0 && since < THINNING_MILLIS) {
                writer.hold(new Writer.Held(header, received, skipped, leftOut, data));
                writer.latest(header.service(), header.resource(),
                    new Writer.Latest(latest.eventId(), reported, header.epoch(), Times.text(header.ts())));
                return;
            }
            writer.release(header.service(), header.resource());
        } else {
            writer.flush(header.service(), header.resource());
        }
        long id = writer.insert(header, new Writer.Row(received, "live", null, skipped, leftOut), data);
        writer.latest(header.service(), header.resource(),
            new Writer.Latest(id, reported, header.epoch(), Times.text(header.ts())));
    }

    /**
     * A state seen for the first time in an epoch, in a snapshot or a later event: stored only if it differs from
     * the last known one, and never as live.
     */
    private void found(EventHeader header, String resource, String data, String reported, Writer.Latest latest,
            long skipped) throws SQLException {
        writer.flush(header.service(), resource);
        String time = Times.text(header.ts());
        long id = latest == null ? 0 : latest.eventId();
        if (latest == null || !StateJson.sameReported(latest.reported(), reported)) {
            String notBefore = latest == null ? null
                : writer.firstGapAfter(header.service(), latest.reportedAt());
            EventHeader row = new EventHeader(header.service(), "state", header.epoch(), header.seq(), header.ts(),
                resource, header.eventId());
            long inserted = writer.insert(row, new Writer.Row(received, "snapshot", notBefore, skipped, 0), data);
            // a second find at the same position is already there, and the one stored stays the last
            id = inserted == 0 ? id : inserted;
        }
        writer.latest(header.service(), resource, new Writer.Latest(id, reported, header.epoch(), time));
    }

    /**
     * A snapshot: a gap unless it is at exactly the saved position, then each resource compared with the last known.
     * A resource that is missing is not known, never removed.
     *
     * @param lastHeard when the stream was last heard, or null if never
     * @param why the reason if the epoch is the same or there is something better to say than a restart
     */
    void snapshot(EventHeader header, Map<String, String> resources, String lastHeard, GapReason why)
            throws SQLException {
        Followed position = writer.stream(header.service());
        writer.flush(header.service());
        if (position == null || !position.epoch().equals(header.epoch()) || position.seq() != header.seq()) {
            String to = Times.text(header.ts());
            String from = position == null ? to : Times.later(position.lastHeard(), lastHeard == null
                ? position.lastHeard() : lastHeard);
            // a clock that has stepped back would put the end before the start
            writer.gap(new Gap(header.service(), Times.earlier(from, to), Times.later(from, to),
                why.of(position, header.epoch()).wire()));
        }
        for (Map.Entry<String, String> resource : resources.entrySet()) {
            String reported = StateJson.reported(resource.getValue());
            if (reported != null) {
                found(header, resource.getKey(), resource.getValue(), reported,
                    writer.latest(header.service(), resource.getKey()), 0);
            }
        }
        writer.stream(new Followed(header.service(), header.epoch(), header.seq(), received, true));
    }
}
