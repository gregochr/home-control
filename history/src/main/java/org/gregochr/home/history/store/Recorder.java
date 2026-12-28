package org.gregochr.home.history.store;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

import tools.jackson.databind.node.ObjectNode;

/**
 * What one event or snapshot becomes: stored, held back, or only compared. Everything happens in the caller's
 * transaction and nothing is kept in memory, so a failed transaction leaves no trace.
 */
final class Recorder {

    private static final Duration THINNING = Duration.ofSeconds(30);

    /** One resource's state as it arrived: its header, its text, that text as a value, and what was passed over. */
    record Report(EventHeader header, String data, ObjectNode state, long skipped) {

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
        Members.Changes changes = members.take(StateJson.reported(report.state()), false, writer.newestGap(service));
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
     * One resource of a snapshot: stored if it is its first of the epoch, if something is found changed, or if its
     * last stored state does not show what is now known and unknown.
     */
    private void seen(Report report) throws SQLException {
        String service = report.header().service();
        Writer.Latest latest = writer.latest(service, report.header().resource());
        Members members = Members.of(latest, report.header().epoch());
        ObjectNode reported = StateJson.reported(report.state());
        Members.Changes changes = members.take(reported, true, writer.newestGap(service));
        boolean first = latest == null || !latest.epoch().equals(report.header().epoch());
        long id = latest == null ? 0 : latest.eventId();
        if (first || !changes.found().isEmpty() || reported != null && !members.shownBy(shown(latest), reported)) {
            long inserted = writer.insert(report.header(), new Writer.Row(received, "snapshot",
                notBefore(service, changes), found(changes), 0, 0), report.data());
            // a second find at the same position is already there, and the one stored stays the last
            id = inserted == 0 ? id : inserted;
        }
        keep(report, members, id);
    }

    private ObjectNode shown(Writer.Latest latest) throws SQLException {
        // what is stored was read as a state before it was stored
        ObjectNode state = Objects.requireNonNull(StateJson.state(writer.stored(latest.eventId()).data()));
        ObjectNode reported = StateJson.reported(state);
        return reported == null ? StateJson.object(null) : reported;
    }

    private void keep(Report report, Members members, long eventId) throws SQLException {
        writer.latest(report.header().service(), report.header().resource(),
            new Writer.Latest(eventId, members.reported(), members.pending(), members.unseen(), members.mark(),
                report.header().epoch(), StateJson.ramping(report.state())));
    }

    private static String found(Members.Changes changes) {
        return changes.found().isEmpty() ? null : StateJson.text(changes.found());
    }

    /** The earliest moment one of the found members was last surely as it was: the start of the gap after it. */
    private String notBefore(String service, Members.Changes changes) throws SQLException {
        Long oldest = changes.since().stream().min(Long::compare).orElse(null);
        return oldest == null ? null : writer.firstGapAfter(service, oldest);
    }
}
