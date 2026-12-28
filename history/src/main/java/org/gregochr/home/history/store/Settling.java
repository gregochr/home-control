package org.gregochr.home.history.store;

import java.time.Duration;
import java.time.Instant;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * When a resource settles in a run of its service: once it has been reporting, and online, for long enough that what
 * is still null has been read and really is null. It is judged by the events' own times and kept in the file.
 *
 * @param at when it settles (UTC text with three decimals), or null while it has not reported online
 * @param done whether it has; a clock that steps back afterwards changes nothing
 */
record Settling(String at, boolean done) {

    /**
     * How long: a healthy slow start fills a member within about 15 s (sonos-service waits 10 s for a first event and
     * then reads, with 5 s for the calls; hue-service reports whole), so this leaves a wide margin.
     */
    static final Duration AFTER = Duration.ofMinutes(2);

    static final Settling NOT_YET = new Settling(null, false);

    /** Whether the wait ends by a report at this time, before what the report says is judged. */
    boolean ends(Instant ts) {
        return !done && at != null && Times.text(ts).compareTo(at) >= 0;
    }

    /**
     * How it stands after a report. An offline resource does not settle, and going offline starts the wait again; a
     * resource that reports nothing has not started. A clock that has stepped back does not put the end off.
     *
     * @param reported the report's {@code reported}, without its null members
     * @param ts the report's time
     */
    Settling after(ObjectNode reported, Instant ts) {
        if (done || ends(ts)) {
            return new Settling(at, true);
        }
        if (reported.isEmpty()) {
            return this;
        }
        JsonNode online = reported.get("online");
        if (online != null && !online.asBoolean()) {
            return NOT_YET;
        }
        String due = Times.text(ts.plus(AFTER));
        return at == null || due.compareTo(at) < 0 ? new Settling(due, false) : this;
    }
}
