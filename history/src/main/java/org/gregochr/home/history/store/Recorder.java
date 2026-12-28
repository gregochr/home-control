package org.gregochr.home.history.store;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import tools.jackson.databind.node.ObjectNode;

/**
 * What one event or snapshot becomes: stored, held back, or only compared. Everything happens in the caller's
 * transaction and nothing is kept in memory, so a failed transaction leaves no trace.
 */
final class Recorder {

    private static final Duration THINNING = Duration.ofSeconds(30);

    /** One resource's state as it arrived: its header, its text, that text as a value, and what was passed over. */
    record Report(EventHeader header, String data, ObjectNode state, long skipped) {

        String time() {
            return Times.text(header.ts());
        }

        @Override
        public String toString() {
            return "Report[header=" + header + ", skipped=" + skipped + "]";
        }
    }

    private final Writer writer;
    private final Instant now;
    private final String received;

    Recorder(Writer writer, Instant now) {
        this.writer = writer;
        this.now = now;
        this.received = Times.text(now);
    }

    /** Stores what has been held back too long; any write of a service does it first. */
    void flushStale(String service) throws SQLException {
        writer.flushStale(service, Times.text(now.minus(THINNING)), received);
    }

    /**
     * One event after the snapshot.
     *
     * @return false for one at or below the saved position, a replay, which changes nothing
     */
    boolean event(EventHeader header, String data) throws SQLException {
        Followed position = writer.stream(header.service());
        if (position == null || !position.epoch().equals(header.epoch())) {
            throw new IllegalStateException("An event arrived before a snapshot of its epoch");
        }
        if (header.seq() <= position.seq()) {
            return false;
        }
        flushStale(header.service());
        long skipped = header.seq() - position.seq() - 1;
        ObjectNode state = "state".equals(header.type()) && header.resource() != null ? StateJson.state(data) : null;
        if (state == null) {
            unread(header, data, skipped);
        } else {
            state(new Report(header, data, state, skipped));
        }
        writer.stream(new Followed(header.service(), header.epoch(), header.seq(), Times.text(header.ts()), true));
        return true;
    }

    /**
     * An event that is no state, or a state that cannot be read: stored, and after a state the one that thinning
     * compares with. What is known stays.
     */
    private void unread(EventHeader header, String data, long skipped) throws SQLException {
        boolean state = "state".equals(header.type()) && header.resource() != null;
        if (state) {
            writer.flush(header.service(), header.resource());
        }
        long id = writer.insert(header, new Writer.Row(received, "live", null, null, skipped, 0), data);
        Writer.Latest latest = state ? writer.latest(header.service(), header.resource()) : null;
        if (latest != null) {
            writer.latest(header.service(), header.resource(), latest.pointingAt(id));
        }
    }

    /** A state event is always stored, unless it is thinned. */
    private void state(Report report) throws SQLException {
        String service = report.header().service();
        String resource = report.header().resource();
        Writer.Latest latest = writer.latest(service, resource);
        Members members = Members.of(latest, report.header().epoch());
        Members.Changes changes = members.take(StateJson.reported(report.state()), false,
            latest == null ? null : latest.reportedAt(), report.header().ts());
        Writer.Stored stored = latest == null ? null : writer.stored(latest.eventId());
        long leftOut = 0;
        long skipped = report.skipped();
        boolean thinnable = stored != null && changes.found().isEmpty() && StateJson.onlyALevelMoved(
            StateJson.state(stored.data()), report.state(), writer.ramping(service, report.header().epoch()));
        if (thinnable) {
            Writer.Held held = writer.held(service, resource);
            if (held != null) {
                leftOut = held.thinned() + 1;
                skipped += held.skipped();
            }
            long since = report.header().ts().toEpochMilli() - Instant.parse(stored.ts()).toEpochMilli();
            // a time that has stepped back is stored, never held
            if (since >= 0 && since < THINNING.toMillis()) {
                writer.hold(new Writer.Held(report.header(), received, skipped, leftOut, report.data()));
                keep(report, members, latest.eventId());
                return;
            }
            writer.release(service, resource);
        } else {
            writer.flush(service, resource);
        }
        long id = writer.insert(report.header(), new Writer.Row(received, "live", notBefore(service, changes),
            found(changes), skipped, leftOut), report.data());
        keep(report, members, id);
    }

    /**
     * A snapshot: a gap unless it is at exactly the saved position, then each resource compared with what is known.
     * A resource that is missing is not known, never removed.
     *
     * @param lastHeard when the stream was last heard, or null if not since the store was made
     * @param why the reason if there is something better to say than a restart or too far behind
     */
    void snapshot(EventHeader header, Map<String, String> resources, String lastHeard, GapReason why)
            throws SQLException {
        Followed position = writer.stream(header.service());
        writer.flush(header.service());
        if (position == null || !position.epoch().equals(header.epoch()) || position.seq() != header.seq()) {
            String to = Times.text(header.ts());
            String from = to;
            if (position != null) {
                from = lastHeard == null ? position.lastHeard() : lastHeard;
            }
            // a clock that has stepped back would put the end before the start
            writer.gap(new Gap(header.service(), Times.earlier(from, to), Times.later(from, to),
                why.of(position, header.epoch()).wire()));
        }
        for (Map.Entry<String, String> resource : resources.entrySet()) {
            ObjectNode state = StateJson.state(resource.getValue());
            if (state != null) {
                EventHeader row = new EventHeader(header.service(), "state", header.epoch(), header.seq(),
                    header.ts(), resource.getKey(), header.eventId());
                seen(new Report(row, resource.getValue(), state, 0));
            }
        }
        writer.stream(new Followed(header.service(), header.epoch(), header.seq(), Times.text(header.ts()), true));
    }

    /**
     * One resource of a snapshot: stored if something is found changed, or if its last stored state does not show
     * what is now known.
     */
    private void seen(Report report) throws SQLException {
        String service = report.header().service();
        Writer.Latest latest = writer.latest(service, report.header().resource());
        Members members = Members.of(latest, report.header().epoch());
        Members.Changes changes = members.take(StateJson.reported(report.state()), true,
            latest == null ? null : latest.reportedAt(), report.header().ts());
        long id = latest == null ? 0 : latest.eventId();
        if (!changes.found().isEmpty() || latest != null && !members.shownBy(shown(latest))) {
            long inserted = writer.insert(report.header(), new Writer.Row(received, "snapshot",
                notBefore(service, changes), found(changes), 0, 0), report.data());
            // a second find at the same position is already there, and the one stored stays the last
            id = inserted == 0 ? id : inserted;
        }
        keep(report, members, id);
    }

    private ObjectNode shown(Writer.Latest latest) throws SQLException {
        ObjectNode state = StateJson.state(writer.stored(latest.eventId()).data());
        return state == null ? StateJson.object(null) : StateJson.reported(state);
    }

    private void keep(Report report, Members members, long eventId) throws SQLException {
        writer.latest(report.header().service(), report.header().resource(),
            new Writer.Latest(eventId, members.reported(), members.known(), members.unseen(), members.previousAt(),
                report.header().epoch(), report.time(), StateJson.ramping(report.state()), members.settling()));
    }

    private static String found(Members.Changes changes) {
        return changes.found().isEmpty() ? null : StateJson.text(changes.found());
    }

    /** The earliest moment one of the found members was last surely as it was, before a gap. */
    private String notBefore(String service, Members.Changes changes) throws SQLException {
        String earliest = null;
        for (String sure : changes.since()) {
            String from = writer.firstGapAfter(service, sure);
            if (from != null) {
                earliest = earliest == null ? from : Times.earlier(earliest, from);
            }
        }
        return earliest;
    }
}
