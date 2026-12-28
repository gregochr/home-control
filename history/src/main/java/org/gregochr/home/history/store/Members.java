package org.gregochr.home.history.store;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * What is known of a resource's {@code reported}, member by member. A service reads a resource a piece at a time
 * after it restarts, so a member that is null or missing and has not yet had a value in this run says nothing: the
 * last known value stays. Its first value in the run is <b>found</b>, compared with the last known one and never
 * live; from then on it is known, and any difference is a change as it happens, to null included.
 */
final class Members {

    /**
     * What one report finds late: the members, and when each was last surely as it was before, where that is known.
     */
    record Changes(List<String> found, List<String> since) {
    }

    /** Left out of every comparison: its id changes at every restart. */
    private static final String ART = "art";

    private final ObjectNode values;
    private final Set<String> known;
    private final ObjectNode unseen;
    private final String previousAt;

    private Members(ObjectNode values, Set<String> known, ObjectNode unseen, String previousAt) {
        this.values = values;
        this.known = known;
        this.unseen = unseen;
        this.previousAt = previousAt;
    }

    /**
     * What is kept of a resource, as it stands for a report of this run. In a new run nothing is known yet, and each
     * member that was is remembered as last sure at the old run's last report.
     *
     * @param latest what is kept, or null for a resource never seen
     * @param epoch the run of the report
     */
    static Members of(Writer.Latest latest, String epoch) {
        if (latest == null) {
            return new Members(StateJson.object(null), new LinkedHashSet<>(), StateJson.object(null), null);
        }
        Set<String> known = StateJson.names(latest.known());
        ObjectNode unseen = StateJson.object(latest.unseen());
        String previousAt = latest.previousAt();
        if (!latest.epoch().equals(epoch)) {
            known.forEach(name -> unseen.set(name, StringNode.valueOf(latest.reportedAt())));
            known.clear();
            previousAt = latest.reportedAt();
        }
        return new Members(StateJson.object(latest.reported()), known, unseen, previousAt);
    }

    /**
     * Takes in one report.
     *
     * @param reported the report's {@code reported}, without its null members
     * @param snapshot whether it is a snapshot, in which every difference was found and none seen happening
     * @param reportedAt when the resource last reported before this, or null
     */
    Changes take(ObjectNode reported, boolean snapshot, String reportedAt) {
        List<String> found = new ArrayList<>();
        List<String> since = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>(reported.propertyNames());
        names.addAll(known);
        for (String name : names) {
            JsonNode value = reported.get(name);
            boolean first = !known.contains(name);
            boolean differs = !ART.equals(name) && !StateJson.same(last(name), value);
            if (differs && (first || snapshot)) {
                found.add(name);
                String sure = first ? lastSure(name) : reportedAt;
                if (sure != null) {
                    since.add(sure);
                }
            }
            keep(name, value);
        }
        return new Changes(found, since);
    }

    /** Whether a stored state shows every member known in this run as it is now. */
    boolean shownBy(ObjectNode stored) {
        return known.stream().filter(name -> !ART.equals(name))
            .allMatch(name -> StateJson.same(stored.get(name), last(name)));
    }

    String reported() {
        return StateJson.text(values);
    }

    String known() {
        return StateJson.text(known);
    }

    String unseen() {
        return StateJson.text(unseen);
    }

    String previousAt() {
        return previousAt;
    }

    private JsonNode last(String name) {
        JsonNode value = values.get(name);
        return value == null || value.isNull() ? null : value;
    }

    private String lastSure(String name) {
        JsonNode at = unseen.get(name);
        return at == null ? previousAt : at.asString();
    }

    private void keep(String name, JsonNode value) {
        if (value == null) {
            values.putNull(name);
        } else {
            values.set(name, value);
            known.add(name);
            unseen.remove(name);
        }
    }
}
