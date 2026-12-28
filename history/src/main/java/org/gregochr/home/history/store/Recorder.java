package org.gregochr.home.history.store;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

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

    /** An event of a run that no snapshot was stored of: the caller's mistake, not the store's. */
    static final class OutOfOrder extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        OutOfOrder() {
            super("An event arrived before a snapshot of its epoch");
        }
    }

    /** Stores what has been held back too long; any write of a service does it first. */
    void flushStale(String service) throws SQLException {
        writer.flushStale(service, Times.text(now.minus(THINNING)), received);
    }

    /**
     * One event after the snapshot.
     *
     * @param lastHeard when the stream was last heard, or null if not since the store was made
     * @return false for one at or below the saved position, a replay, which changes nothing
     */
    boolean event(EventHeader header, String data, String lastHeard) throws SQLException {
        Followed position = writer.stream(header.service());
        if (position == null || !position.epoch().equals(header.epoch())) {
            throw new OutOfOrder();
        }
        if (header.seq() <= position.seq()) {
            return false;
        }
        flushStale(header.service());
        long skipped = header.seq() - position.seq() - 1;
        ObjectNode state = "state".equals(header.type()) && header.resource() != null ? StateJson.state(data) : null;
        String heard = lastHeard == null ? position.lastHeard() : lastHeard;
        if (state == null) {
            unread(header, data, skipped, heard);
        } else {
            state(new Report(header, data, state, skipped), heard);
        }
        writer.stream(new Followed(header.service(), header.epoch(), header.seq(), Times.text(header.ts()), true));
        return true;
    }

    /**
     * An event that is no state, or a state that cannot be read: stored, and after a state the one that thinning
     * compares with. What is known stays, but the chain of an unreadable state's resource breaks.
     */
    private void unread(EventHeader header, String data, long skipped, String heard) throws SQLException {
        boolean state = "state".equals(header.type()) && header.resource() != null;
        if (state) {
            writer.flush(header.service(), header.resource());
        }
        long id = writer.insert(header, new Writer.Row(received, "live", null, skipped, 0), data);
        Writer.Latest latest = state ? writer.latest(header.service(), header.resource()) : null;
        if (latest != null) {
            broken(header.service(), header.resource(), latest.pointingAt(id), heard, latest.ramping());
        }
    }

    /**
     * Breaks the chain of everything of a service: something of it was lost, and what cannot be told.
     *
     * @param lastHeard when the stream was last heard before the loss, or null if not since the store was made
     */
    void breakAll(String service, String lastHeard) throws SQLException {
        Followed position = writer.stream(service);
        if (position == null) {
            return;
        }
        String heard = lastHeard == null ? position.lastHeard() : lastHeard;
        for (String resource : writer.resources(service)) {
            Writer.Latest latest = writer.latest(service, resource);
            broken(service, resource, latest, heard, latest.ramping());
        }
    }

    /** Breaks the chain of every member of a resource. */
    private void broken(String service, String resource, Writer.Latest latest, String heard, boolean ramping)
            throws SQLException {
        Members members = Members.of(latest);
        members.broken(heard);
        writer.latest(service, resource, new Writer.Latest(latest.eventId(), members.reported(), members.silent(),
            members.unsure(), members.broke(), latest.epoch(), ramping));
    }

    /** A state event is always stored, unless it is thinned. */
    private void state(Report report, String heard) throws SQLException {
        String service = report.header().service();
        String resource = report.header().resource();
        Writer.Latest latest = writer.latest(service, resource);
        Members members = Members.of(latest);
        Members.Changes changes = members.take(StateJson.reported(report.state()), false, heard,
            Times.text(report.header().ts()));
        Writer.Stored stored = latest == null ? null : writer.stored(latest.eventId());
        long leftOut = 0;
        long skipped = report.skipped();
        // the first state of a resource in a run is always stored
        boolean thinnable = stored != null && latest.epoch().equals(report.header().epoch())
            && changes.found().isEmpty() && StateJson.onlyALevelMoved(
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
        long id = writer.insert(report.header(), new Writer.Row(received, "live", found(changes), skipped,
            leftOut), report.data());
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
        String service = header.service();
        Followed position = writer.stream(service);
        writer.flush(service);
        String to = Times.text(header.ts());
        String heard = to;
        if (position != null) {
            heard = lastHeard == null ? position.lastHeard() : lastHeard;
        }
        boolean gap = position == null || !position.epoch().equals(header.epoch()) || position.seq() != header.seq();
        if (gap) {
            // a clock that has stepped back would put the end before the start
            writer.gap(new Gap(service, Times.earlier(heard, to), Times.later(heard, to),
                why.of(position, header.epoch()).wire()));
        }
        Map<String, ObjectNode> states = new LinkedHashMap<>();
        resources.forEach((resource, data) -> {
            ObjectNode state = StateJson.state(data);
            if (state != null) {
                states.put(resource, state);
            }
        });
        for (String resource : writer.resources(service)) {
            boolean there = states.containsKey(resource);
            if (gap || !there) {
                Writer.Latest latest = writer.latest(service, resource);
                // a resource that is not there is not known to be ramping
                broken(service, resource, latest, heard, there && latest.ramping());
            }
        }
        for (Map.Entry<String, ObjectNode> state : states.entrySet()) {
            EventHeader row = new EventHeader(service, "state", header.epoch(), header.seq(), header.ts(),
                state.getKey(), header.eventId());
            seen(new Report(row, resources.get(state.getKey()), state.getValue(), 0), heard);
        }
        writer.stream(new Followed(service, header.epoch(), header.seq(), to, true));
    }

    /**
     * One resource of a snapshot: stored if it is its first of the epoch, if something is found changed, or if its
     * last stored state does not show what is now known and unknown.
     */
    private void seen(Report report, String heard) throws SQLException {
        String service = report.header().service();
        Writer.Latest latest = writer.latest(service, report.header().resource());
        Members members = Members.of(latest);
        ObjectNode reported = StateJson.reported(report.state());
        Members.Changes changes = members.take(reported, true, heard, Times.text(report.header().ts()));
        // null if the report says nothing of any member, and then there is nothing it shows that another lacks
        Set<String> unknown = reported == null ? null : StateJson.unknownNames(reported);
        boolean first = latest == null || !latest.epoch().equals(report.header().epoch());
        long id = latest == null ? 0 : latest.eventId();
        if (first || !changes.found().isEmpty() || unknown != null && !members.shownBy(shown(latest), unknown)) {
            long inserted = writer.insert(report.header(), new Writer.Row(received, "snapshot",
                found(changes), 0, 0), report.data());
            // a second find at the same position is already there, and the one stored stays the last
            id = inserted == 0 ? id : inserted;
        }
        keep(report, members, id);
    }

    /** What the last stored state of a resource shows, or null if it shows nothing. */
    private ObjectNode shown(Writer.Latest latest) throws SQLException {
        // an event that could not be read may be the last stored
        ObjectNode state = StateJson.state(writer.stored(latest.eventId()).data());
        return state == null ? null : StateJson.reported(state);
    }

    private void keep(Report report, Members members, long eventId) throws SQLException {
        writer.latest(report.header().service(), report.header().resource(),
            new Writer.Latest(eventId, members.reported(), members.silent(), members.unsure(), members.broke(),
                report.header().epoch(), StateJson.ramping(report.state())));
    }

    private static String found(Members.Changes changes) {
        return changes.found().isEmpty() ? null : StateJson.text(changes.found());
    }
}
