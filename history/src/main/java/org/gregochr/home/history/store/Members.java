package org.gregochr.home.history.store;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What is known of a resource's {@code reported}, member by member, and one rule: a member's difference is seen
 * happening (<b>live</b>) only if the report of this resource directly before it, in the same unbroken stream, said
 * that member. In every other case it is <b>found</b>.
 *
 * <p>A report says every member of a {@code reported} that is there, null and missing included, but those it names
 * in {@code reported.unknown}. It says nothing of any member if it has no {@code reported} or its {@code unknown}
 * cannot be read. The chain also breaks, for every member, at a gap and at a snapshot without a readable state of
 * the resource. What is kept of a broken member is the last moment its value was known to hold: when the stream was
 * last heard before whatever broke the chain first. No later break, restart or clock moves it.
 */
final class Members {

    /**
     * What one report finds late: each member, with the last moment its old value is known to have held, or null
     * if that is not known.
     */
    record Changes(Map<String, String> found) {
    }

    /** Left out of every comparison: its id changes at every restart. */
    private static final String ART = "art";

    private final ObjectNode values;
    /** The names the report before did not say; null if it said nothing, or the chain has broken since. */
    private Set<String> silent;
    /** For each member not said since: when its value last surely held, or null if it was never known. */
    private final ObjectNode unsure;
    /** While {@link #silent} is null: when everything not in {@link #unsure} last held; null if nothing ever did. */
    private String broke;

    private Members(ObjectNode values, Set<String> silent, ObjectNode unsure, String broke) {
        this.values = values;
        this.silent = silent;
        this.unsure = unsure;
        this.broke = broke;
    }

    /**
     * What is kept of a resource.
     *
     * @param latest what is kept, or null for a resource never seen
     */
    static Members of(Writer.Latest latest) {
        if (latest == null) {
            return new Members(StateJson.object(null), null, StateJson.object(null), null);
        }
        return new Members(StateJson.object(latest.reported()),
            latest.silent() == null ? null : StateJson.names(latest.silent()), StateJson.object(latest.unsure()),
            latest.broke());
    }

    /**
     * The chain breaks for every member.
     *
     * @param lastHeard when the stream was last heard before what broke it
     */
    void broken(String lastHeard) {
        if (silent == null) {
            return;
        }
        for (String name : silent) {
            if (!unsure.has(name)) {
                unsure.putNull(name);
            }
        }
        // whatever else was said held until now
        broke = lastHeard;
        silent = null;
    }

    /**
     * The chain breaks for every member, and no moment is kept of when any last held: the service's clock has moved
     * back, so none of them can be ordered against what comes.
     */
    void forget() {
        broken(null);
        undate();
    }

    /**
     * Keeps no moment, and breaks nothing: the service's clock stepped back while it was followed, so nothing was
     * missed and what was said before still follows on, but no moment from before can be ordered against what comes.
     */
    void undate() {
        unsure.propertyNames().forEach(unsure::putNull);
        // what broke before this has a moment of the old clock too
        broke = null;
    }

    /**
     * Takes in one report.
     *
     * @param reported the report's {@code reported} without its null members, or null if it has none
     * @param snapshot whether it is a snapshot, in which every difference was found and none seen happening
     * @param lastHeard when the stream was last heard before this report
     * @param at the report's own time
     */
    Changes take(ObjectNode reported, boolean snapshot, String lastHeard, String at) {
        Changes changes = new Changes(new LinkedHashMap<>());
        Set<String> unknown = reported == null ? null : StateJson.unknownNames(reported);
        if (unknown == null) {
            broken(lastHeard);
            return changes;
        }
        unknown.forEach(name -> notKnown(name, lastHeard));
        Set<String> said = said(reported, unknown);
        for (String name : said) {
            if (snapshot || silent == null || silent.contains(name)) {
                judge(name, reported.get(name), lastHeard, at, changes);
            }
            keep(name, reported.get(name));
        }
        silent = unknown;
        broke = null;
        return changes;
    }

    /** A member the report only names as unknown: what is held of it last held before the chain first broke. */
    private void notKnown(String name, String lastHeard) {
        if (unsure.has(name)) {
            return;
        }
        String held = silent == null ? broke : silent.contains(name) ? null : lastHeard;
        if (held != null) {
            unsure.put(name, held);
        }
    }

    /** The members this report says, those it leaves out as empty among them. */
    private Set<String> said(ObjectNode reported, Set<String> unknown) {
        Set<String> said = new LinkedHashSet<>(reported.propertyNames());
        said.addAll(values.propertyNames());
        // one never known and now said empty is known from here on
        said.addAll(unsure.propertyNames());
        if (silent != null) {
            said.addAll(silent);
        }
        said.removeAll(unknown);
        said.remove(StateJson.UNKNOWN);
        return said;
    }

    /** Whether a stored state shows what this report did not know, and every member it said as it is now kept. */
    boolean shownBy(ObjectNode stored, Set<String> unknown) {
        return stored != null && unknown.equals(StateJson.unknownNames(stored)) && values.propertyNames().stream()
            .filter(name -> !ART.equals(name) && !unknown.contains(name))
            .allMatch(name -> StateJson.same(stored.get(name), last(name)));
    }

    String reported() {
        return StateJson.text(values);
    }

    String silent() {
        return silent == null ? null : StateJson.text(silent);
    }

    String unsure() {
        return StateJson.text(unsure);
    }

    String broke() {
        return broke;
    }

    /** A value that was not seen happening: found if it differs from the last known one. */
    private void judge(String name, JsonNode value, String lastHeard, String at, Changes changes) {
        if (ART.equals(name) || StateJson.same(last(name), value)) {
            return;
        }
        String held;
        if (unsure.has(name)) {
            held = unsure.get(name).isNull() ? null : unsure.get(name).asString();
        } else if (silent == null) {
            held = broke;
        } else {
            held = silent.contains(name) ? null : lastHeard;
        }
        // a moment later than the report's own is from a clock that has stepped back, and cannot be ordered
        changes.found().put(name, held == null || held.compareTo(at) > 0 ? null : held);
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
        unsure.remove(name);
    }
}
