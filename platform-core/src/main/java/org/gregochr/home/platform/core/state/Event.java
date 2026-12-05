package org.gregochr.home.platform.core.state;

import java.time.Instant;
import java.util.Objects;

import org.gregochr.home.platform.core.ResourceKey;

/**
 * One event of a service's stream.
 *
 * @param type the kind of event
 * @param service the service that emitted it
 * @param resource the resource path, such as {@code rooms/lounge}; null exactly for a snapshot
 * @param seq the service's sequence number; a snapshot carries the seq of the last event it includes
 * @param epoch identifies one run of the service: it changes on every restart
 * @param ts when the event was created
 * @param data the payload: {@link SnapshotData}, {@link ResourceState}, {@link CommandEventData} or, for an
 *     occurrence, a service-defined value
 */
public record Event(EventType type, ResourceKey service, String resource, long seq, String epoch, Instant ts,
        Object data) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part other than {@code resource} is null
     * @throws IllegalArgumentException if a snapshot has a resource, or any other event has none
     */
    public Event {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(epoch, "epoch");
        Objects.requireNonNull(ts, "ts");
        Objects.requireNonNull(data, "data");
        if ((type == EventType.SNAPSHOT) != (resource == null)) {
            throw new IllegalArgumentException("Only a snapshot has no resource, and a snapshot never has one");
        }
    }

    /**
     * Returns the SSE event ID, which a client sends back as {@code Last-Event-ID}.
     *
     * @return {@code <epoch>-<seq>}
     */
    public String id() {
        return epoch + "-" + seq;
    }
}
