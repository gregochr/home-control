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
    /** How much less than the ticker's the service's time may run before its clock is taken to have moved back. */
    private static final Duration SHORT_BY = Duration.ofMinutes(1);
    /** How much earlier than last heard a time may be before the service's clock is taken to have stepped back. */
    private static final Duration STEP_BACK = Duration.ofSeconds(1);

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
        // a replay, which is older than what was heard, has gone by now
        if (steppedBack(heard, header.ts())) {
            undateAll(header.service());
            heard = null;
        }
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

    /** Whether a time of the service is more than a second earlier than when its stream was last heard. */
    static boolean steppedBack(String lastHeard, Instant time) {
        return lastHeard != null
            && Instant.parse(lastHeard).toEpochMilli() - time.toEpochMilli() > STEP_BACK.toMillis();
    }

    /**
     * Keeps no moment of anything of the service: they are of a clock that has since been set back, and would date
     * what is found later. Nothing is broken by it.
     */
    private void undateAll(String service) throws SQLException {
        for (String resource : writer.resources(service)) {
            Writer.Latest latest = writer.latest(service, resource);
            Members members = Members.of(latest);
            members.undate();
            keep(service, resource, latest, members, latest.ramping());
        }
    }

    /**
     * A heartbeat's time, looked at for a clock set back while connected: if it was, no moment is kept and the time is
     * saved as last heard at once.
     *
     * @param lastHeard when the stream was last heard, or null if not since the store was made
     * @param upTo the service's time
     */
    void heartbeat(String service, String lastHeard, Instant upTo) throws SQLException {
        Followed position = writer.stream(service);
        if (position != null && steppedBack(lastHeard == null ? position.lastHeard() : lastHeard, upTo)) {
            undateAll(service);
            writer.stream(new Followed(service, position.epoch(), position.seq(), Times.text(upTo), true));
        }
    }

    /**
     * The gap before a snapshot. Over a clock set back its ends are of different readings of the clock, so where it
     * ends cannot be said.
     */
    private static Gap missed(EventHeader header, Followed position, String heard, boolean movedBack, GapReason why) {
        String resumed = Times.text(header.ts());
        return movedBack
            ? new Gap(header.service(), heard, null, GapReason.CLOCK_MOVED_BACK.wire(), resumed)
            : new Gap(header.service(), heard, resumed, why.of(position, header.epoch()).wire(), resumed);
    }

    /**
     * Whether the service's clock has been set back since the stream was last heard: the snapshot is earlier than
     * that, or the service's time between them is short of the ticker's by more than a minute.
     */
    private static boolean movedBack(String heard, Instant ts, Long ran) {
        if (Times.text(ts).compareTo(heard) < 0) {
            return true;
        }
        return ran != null && ran - (ts.toEpochMilli() - Instant.parse(heard).toEpochMilli()) > SHORT_BY.toMillis();
    }

    /**
     * Breaks the chain of every member of a resource. With no time, the service's clock has moved and no earlier
     * moment of it is kept.
     */
    private void broken(String service, String resource, Writer.Latest latest, String heard, boolean ramping)
            throws SQLException {
        Members members = Members.of(latest);
        if (heard == null) {
            members.forget();
        } else {
            members.broken(heard);
        }
        keep(service, resource, latest, members, ramping);
    }

    /** Saves what is now kept of a resource that has no new stored state. */
    private void keep(String service, String resource, Writer.Latest latest, Members members, boolean ramping)
            throws SQLException {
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
     * @param ran the milliseconds of the ticker since then, or null if the store did not see it move
     * @param why the reason if there is something better to say than a restart or too far behind
     */
    void snapshot(EventHeader header, Map<String, String> resources, String lastHeard, Long ran, GapReason why)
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
        boolean movedBack = gap && position != null && movedBack(heard, header.ts(), ran);
        if (gap) {
            writer.gap(missed(header, position, heard, movedBack, why));
        }
        Map<String, ObjectNode> states = readable(resources);
        String known = knownAt(service, position, heard, header.ts(), movedBack);
        breakBefore(service, states.keySet(), gap, known);
        for (Map.Entry<String, ObjectNode> state : states.entrySet()) {
            EventHeader row = new EventHeader(service, "state", header.epoch(), header.seq(), header.ts(),
                state.getKey(), header.eventId());
            seen(new Report(row, resources.get(state.getKey()), state.getValue(), 0), known);
        }
        writer.stream(new Followed(service, header.epoch(), header.seq(), to, true));
    }

    /**
     * The moment a snapshot's finds may be dated from: when the stream was last heard, or none over a clock set back,
     * with a gap or without, when no earlier moment of the service is kept either.
     */
    private String knownAt(String service, Followed position, String heard, Instant at, boolean movedBack)
            throws SQLException {
        if (position != null && steppedBack(heard, at)) {
            undateAll(service);
            return null;
        }
        return movedBack ? null : heard;
    }

    /** Breaks what a snapshot's gap broke, or else what it does not show. */
    private void breakBefore(String service, Set<String> shown, boolean gap, String heard) throws SQLException {
        for (String resource : writer.resources(service)) {
            boolean there = shown.contains(resource);
            if (gap || !there) {
                Writer.Latest latest = writer.latest(service, resource);
                // a resource that is not there is not known to be ramping
                broken(service, resource, latest, heard, there && latest.ramping());
            }
        }
    }

    /** The resources of a snapshot whose state can be read. */
    private static Map<String, ObjectNode> readable(Map<String, String> resources) {
        Map<String, ObjectNode> states = new LinkedHashMap<>();
        resources.forEach((resource, data) -> {
            ObjectNode state = StateJson.state(data);
            if (state != null) {
                states.put(resource, state);
            }
        });
        return states;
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
