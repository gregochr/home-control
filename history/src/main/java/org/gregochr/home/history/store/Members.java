package org.gregochr.home.history.store;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What is known of a resource's {@code reported}, member by member. A service names in {@code reported.unknown} the
 * members it does not know yet: they say nothing, whatever they show, and keep their last known value. Every other
 * member is said, a null or missing one included, from the first {@code reported} of the epoch that is not null. The
 * first saying of a member in an epoch is <b>found</b>, compared with the last known value and never live; after that
 * a difference is a change as it happens, except in a snapshot, where none was seen happening.
 *
 * <p>When a member was last surely as it is kept is told by order, never by a clock: the number of the newest gap of
 * the service at that moment.
 */
final class Members {

    /**
     * What one report finds late: the members, and for those whose last sure moment is known, the newest gap there
     * was at it.
     */
    record Changes(List<String> found, List<Long> since) {
    }

    /** Left out of every comparison: its id changes at every restart. */
    private static final String ART = "art";
    /** The names of the members the service does not know yet: never a change itself. */
    private static final String UNKNOWN = "unknown";

    private final ObjectNode values;
    /** Named unknown and not yet said in this epoch; null while nothing has been said in it. */
    private Set<String> pending;
    /** For each member that the last report did not say: the newest gap when it was last sure. */
    private final ObjectNode unseen;
    /** The newest gap at the last report that said something, or null if none has. */
    private Long mark;

    private Members(ObjectNode values, Set<String> pending, ObjectNode unseen, Long mark) {
        this.values = values;
        this.pending = pending;
        this.unseen = unseen;
        this.mark = mark;
    }

    /**
     * What is kept of a resource, as it stands for a report of this epoch. In a new epoch nothing has been said yet,
     * and each member is remembered as last sure when it was.
     *
     * @param latest what is kept, or null for a resource never seen
     * @param epoch the run of the report
     */
    static Members of(Writer.Latest latest, String epoch) {
        if (latest == null) {
            return new Members(StateJson.object(null), null, StateJson.object(null), null);
        }
        ObjectNode values = StateJson.object(latest.reported());
        ObjectNode unseen = StateJson.object(latest.unseen());
        Set<String> pending = latest.pending() == null ? null : StateJson.names(latest.pending());
        if (!latest.epoch().equals(epoch)) {
            pending = null;
            for (String name : values.propertyNames()) {
                remember(unseen, name, latest.mark());
            }
        }
        return new Members(values, pending, unseen, latest.mark());
    }

    /**
     * Takes in one report.
     *
     * @param reported the report's {@code reported} without its null members, or null if it has none
     * @param snapshot whether it is a snapshot, in which every difference was found and none seen happening
     * @param newestGap the number of the service's newest gap now, or 0
     */
    Changes take(ObjectNode reported, boolean snapshot, long newestGap) {
        Changes changes = new Changes(new ArrayList<>(), new ArrayList<>());
        if (reported == null) {
            return changes;
        }
        Set<String> unknown = StateJson.names(reported.path(UNKNOWN));
        for (String name : unknown) {
            remember(unseen, name, mark);
        }
        Set<String> names = new LinkedHashSet<>(reported.propertyNames());
        names.addAll(values.propertyNames());
        if (pending != null) {
            names.addAll(pending);
        }
        names.removeAll(unknown);
        names.remove(UNKNOWN);
        for (String name : names) {
            if (snapshot || pending == null || pending.contains(name)) {
                judge(name, reported.get(name), changes);
            } else {
                keep(name, reported.get(name));
            }
        }
        if (pending == null) {
            pending = new LinkedHashSet<>(unknown);
        } else {
            pending.removeAll(names);
        }
        mark = newestGap;
        return changes;
    }

    /** Whether a stored state shows every member that this report said as it is now kept. */
    boolean shownBy(ObjectNode stored, ObjectNode reported) {
        Set<String> unsaid = StateJson.names(reported.path(UNKNOWN));
        return StateJson.names(stored.path(UNKNOWN)).equals(unsaid) && values.propertyNames().stream()
            .filter(name -> !ART.equals(name) && !unsaid.contains(name))
            .allMatch(name -> StateJson.same(stored.get(name), last(name)));
    }

    String reported() {
        return StateJson.text(values);
    }

    String pending() {
        return pending == null ? null : StateJson.text(pending);
    }

    String unseen() {
        return StateJson.text(unseen);
    }

    Long mark() {
        return mark;
    }

    /** A value that was not seen happening: found if it differs from the last known one. */
    private void judge(String name, JsonNode value, Changes changes) {
        if (!ART.equals(name) && !StateJson.same(last(name), value)) {
            changes.found().add(name);
            JsonNode sure = unseen.get(name);
            Long since = sure == null ? mark : Long.valueOf(sure.asLong());
            if (since != null) {
                changes.since().add(since);
            }
        }
        keep(name, value);
    }

    /** Notes when a member was last sure, unless that is noted already or nothing was ever said. */
    private static void remember(ObjectNode unseen, String name, Long mark) {
        if (mark != null && !unseen.has(name)) {
            unseen.put(name, mark.longValue());
        }
    }

    private JsonNode last(String name) {
        JsonNode value = values.get(name);
        return value == null || value.isNull() ? null : value;
    }

    private void keep(String name, JsonNode value) {
        if (value == null) {
            values.putNull(name);
        } else {
            values.set(name, value);
        }
        unseen.remove(name);
    }
}
