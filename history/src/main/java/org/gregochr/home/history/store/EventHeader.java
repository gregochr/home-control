package org.gregochr.home.history.store;

import java.time.Instant;
import java.util.Objects;

/**
 * The header of one event of a service's stream, as the follower hands it over: the envelope without its
 * {@code data}, and the event's id.
 *
 * @param service the service's name, such as {@code sonos}
 * @param type {@code snapshot}, {@code state}, {@code occurrence}, {@code command} or a type this version does not know
 * @param epoch the run of the service
 * @param seq the event's place in that run
 * @param ts the service's time
 * @param resource the resource path, or null for a snapshot
 * @param eventId the SSE id; the store resumes from epoch and seq, which make the same id
 */
public record EventHeader(String service, String type, String epoch, long seq, Instant ts, String resource,
        String eventId) {

    /** Refuses a header without a service, type, epoch or time. */
    public EventHeader {
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(epoch, "epoch");
        Objects.requireNonNull(ts, "ts");
        if (seq < 0) {
            throw new IllegalArgumentException("seq must not be negative");
        }
    }

    /** Without the resource and the id: a room's name is not for a log. */
    @Override
    public String toString() {
        return "EventHeader[service=" + service + ", type=" + type + ", epoch=" + epoch + ", seq=" + seq + ", ts="
            + ts + "]";
    }
}
