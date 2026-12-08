package org.gregochr.home.deck.events;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One decoded event of a service's stream: what the adapter needs of the platform's envelope (PLAN 3.4) and
 * nothing else. Every kind carries the {@code epoch} and {@code seq} that order it.
 */
public sealed interface Envelope permits Envelope.Snapshot, Envelope.Change, Envelope.CommandEvent, Envelope.Other {

    /**
     * The run of the service that wrote the event.
     *
     * @return the epoch
     */
    String epoch();

    /**
     * The event's place in that run.
     *
     * @return the sequence number
     */
    long seq();

    /**
     * Every resource's state, opening a stream.
     *
     * @param epoch the service's run
     * @param seq the event's sequence number
     * @param views the kept views by resource path, in the order the snapshot listed them
     * @param unexpected the paths whose reported state had an unexpected shape (their views are all unknown)
     */
    record Snapshot(String epoch, long seq, Map<String, View> views, List<String> unexpected) implements Envelope {

        /** Copies the collections, keeping the order. */
        public Snapshot {
            views = Collections.unmodifiableMap(new LinkedHashMap<>(views));
            unexpected = List.copyOf(unexpected);
        }
    }

    /**
     * One resource's full state after a change.
     *
     * @param epoch the service's run
     * @param seq the event's sequence number
     * @param path the resource path, such as {@code rooms/lounge}
     * @param view the decoded view, or null for a path of a kind the adapter does not keep
     * @param unexpectedShape true if the resource's reported state had an unexpected shape
     */
    record Change(String epoch, long seq, String path, View view, boolean unexpectedShape) implements Envelope {
    }

    /**
     * A command's final outcome.
     *
     * @param epoch the service's run
     * @param seq the event's sequence number
     * @param outcome what the event says
     */
    record CommandEvent(String epoch, long seq, CommandOutcome outcome) implements Envelope {
    }

    /**
     * An event of a kind the adapter ignores ({@code occurrence} or anything newer). It still orders the stream.
     *
     * @param epoch the service's run
     * @param seq the event's sequence number
     */
    record Other(String epoch, long seq) implements Envelope {
    }
}
