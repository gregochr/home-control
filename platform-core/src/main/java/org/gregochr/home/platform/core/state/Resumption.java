package org.gregochr.home.platform.core.state;

import java.util.List;

/** How a subscriber's stream opens: by replaying what it missed, or with a fresh snapshot. */
public sealed interface Resumption {

    /**
     * Replay: the events after the client's {@code Last-Event-ID}, in {@code seq} order. Possibly empty.
     *
     * @param events the missed events
     */
    record Replay(List<Event> events) implements Resumption {

        /** Copies the list. */
        public Replay {
            events = List.copyOf(events);
        }
    }

    /**
     * A fresh snapshot of every resource.
     *
     * @param event the snapshot event
     */
    record Snapshot(Event event) implements Resumption {
    }
}
