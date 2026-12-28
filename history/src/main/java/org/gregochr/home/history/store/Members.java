package org.gregochr.home.history.store;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/**
 * What is known of a resource's {@code reported}, member by member. A service reads a resource a piece at a time
 * after it restarts, so until the resource settles (see {@link Settling}) a member that is null or missing and has not
 * yet had a value in this run says nothing: the last known value stays. Its first value in that time is <b>found</b>,
 * compared with the last known one and never live. A null that has stood until the resource settles is said: what was
 * last known before it is found cleared, and from then on any difference is a change as it happens, to null and from
 * null included.
 */
final class Members {

    /**
     * What one report finds late: each member with the value found, null for one found cleared; and when each was
     * last surely as it was before, where that is known.
     */
    record Changes(ObjectNode found, List<String> since) {
    }

    /** Left out of every comparison: its id changes at every restart. */
    private static final String ART = "art";
    /** Present only when true, so a resource that reports itself online without it says it is not gone. */
    private static final String GONE = "gone";

    private final ObjectNode values;
    private final Set<String> known;
    private final ObjectNode unseen;
    private final String previousAt;
    private Settling settling;

    private Members(ObjectNode values, Set<String> known, ObjectNode unseen, String previousAt, Settling settling) {
        this.values = values;
        this.known = known;
        this.unseen = unseen;
        this.previousAt = previousAt;
        this.settling = settling;
    }

    /**
     * What is kept of a resource, as it stands for a report of this run. In a new run nothing is known yet, it has not
     * settled, and each member that was known is remembered as last sure at the old run's last report.
     *
     * @param latest what is kept, or null for a resource never seen
     * @param epoch the run of the report
     */
    static Members of(Writer.Latest latest, String epoch) {
        if (latest == null) {
            return new Members(StateJson.object(null), new LinkedHashSet<>(), StateJson.object(null), null,
                Settling.NOT_YET);
        }
        Set<String> known = StateJson.names(latest.known());
        ObjectNode unseen = StateJson.object(latest.unseen());
        String previousAt = latest.previousAt();
        Settling settling = latest.settling();
        if (!latest.epoch().equals(epoch)) {
            known.forEach(name -> unseen.set(name, StringNode.valueOf(latest.reportedAt())));
            known.clear();
            previousAt = latest.reportedAt();
            settling = Settling.NOT_YET;
        }
        return new Members(StateJson.object(latest.reported()), known, unseen, previousAt, settling);
    }

    /**
     * Takes in one report: first any null that has stood by its time, then what it says.
     *
     * @param reported the report's {@code reported}, without its null members
     * @param snapshot whether it is a snapshot, in which every difference was found and none seen happening
     * @param reportedAt when the resource last reported before this, or null
     * @param ts the report's time
     */
    Changes take(ObjectNode reported, boolean snapshot, String reportedAt, Instant ts) {
        Changes changes = new Changes(StateJson.object(null), new ArrayList<>());
        boolean settled = settling.done() || settling.ends(ts);
        if (settled && !settling.done()) {
            values.propertyNames().stream().filter(name -> !known.contains(name)).toList()
                .forEach(name -> judge(name, null, lastSure(name), changes));
        }
        Set<String> names = new LinkedHashSet<>(reported.propertyNames());
        names.addAll(known);
        if (reported.path("online").asBoolean(false) && values.has(GONE)) {
            names.add(GONE);
        }
        for (String name : names) {
            boolean first = !settled && !known.contains(name);
            if (first || snapshot) {
                judge(name, reported.get(name), first ? lastSure(name) : reportedAt, changes);
            } else {
                keep(name, reported.get(name));
            }
        }
        settling = settling.after(reported, ts);
        return changes;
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

    Settling settling() {
        return settling;
    }

    /** A value that was not seen happening: found if it differs from the last known one. */
    private void judge(String name, JsonNode value, String sure, Changes changes) {
        if (!ART.equals(name) && !StateJson.same(last(name), value)) {
            changes.found().set(name, value == null ? changes.found().nullNode() : value);
            if (sure != null) {
                changes.since().add(sure);
            }
        }
        keep(name, value);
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
        }
        known.add(name);
        unseen.remove(name);
    }
}
