package org.gregochr.home.platform.core.state;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * A service's sequence numbers, its ring of the last {@value #RING_CAPACITY} events and its subscribers.
 *
 * <p>It is not thread-safe by itself: every method that changes it or reads its sequence runs under the
 * {@link StateStore}'s lock, which is what makes {@code seq} order equal delivery order. Under that lock it only
 * appends to the ring and to subscriber queues; delivery happens on each subscriber's own sender thread.
 */
final class EventLog {

    /** How many events the ring keeps. */
    static final int RING_CAPACITY = 1000;

    /** How many subscribers may be connected at once. */
    static final int MAX_SUBSCRIBERS = 32;

    private final ResourceKey service;
    private final Clock clock;
    private final LongSupplier ticker;
    private final Scheduler scheduler;
    private final String epoch;
    private final ArrayDeque<Event> ring = new ArrayDeque<>();
    private final Set<Subscriber> subscribers = ConcurrentHashMap.newKeySet();
    private long seq;

    EventLog(ResourceKey service, Clock clock, LongSupplier ticker, Scheduler scheduler, UUID epoch) {
        this.service = service;
        this.clock = clock;
        this.ticker = ticker;
        this.scheduler = scheduler;
        this.epoch = epoch.toString();
    }

    String epoch() {
        return epoch;
    }

    long seq() {
        return seq;
    }

    int subscriberCount() {
        return subscribers.size();
    }

    /** Gives the event the next {@code seq}, keeps it in the ring and queues it for every subscriber. */
    Event append(EventType type, String resource, Object data) {
        seq++;
        Event event = new Event(type, service, resource, seq, epoch, clock.instant(), data);
        if (ring.size() >= RING_CAPACITY) {
            ring.removeFirst();
        }
        ring.addLast(event);
        for (Subscriber subscriber : subscribers) {
            subscriber.offer(event);
        }
        return event;
    }

    /** Queues a heartbeat saying the time it is now, on the clock that stamps events. */
    void heartbeat(Subscriber subscriber) {
        subscriber.heartbeat(clock.instant());
    }

    /**
     * Decides how a stream resumes. It replays only if the ID parses, its epoch is the current one, its {@code seq}
     * is not ahead of the service, and the event right after it is still in the ring, so nothing in between has
     * been evicted. Anything else, a partial replay included, gets a fresh snapshot.
     */
    Resumption resume(String lastEventId, Map<String, ResourceState> states) {
        long lastSeq = parseSeq(lastEventId);
        // The ring is contiguous, so its oldest event is seq - ring.size() + 1; the sentinel -1 never reaches it.
        if (lastSeq <= seq && lastSeq >= seq - ring.size()) {
            List<Event> missed = ring.stream().filter(event -> event.seq() > lastSeq).toList();
            return new Resumption.Replay(missed);
        }
        return new Resumption.Snapshot(snapshot(states));
    }

    private Event snapshot(Map<String, ResourceState> states) {
        return new Event(EventType.SNAPSHOT, service, null, seq, epoch, clock.instant(), new SnapshotData(states));
    }

    /** Returns the {@code seq} in an ID of this epoch, or -1 for anything else. IDs are {@code <epoch>-<seq>}. */
    private long parseSeq(String lastEventId) {
        if (lastEventId == null) {
            return -1;
        }
        int cut = lastEventId.lastIndexOf('-');
        if (cut < 0 || !lastEventId.substring(0, cut).equals(epoch)) {
            return -1;
        }
        try {
            return Long.parseLong(lastEventId.substring(cut + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Registers a subscriber, seeded with how its stream resumes. The caller starts it after releasing the lock.
     *
     * @throws CommandRejectedException with {@code subscriber-limit} if {@value #MAX_SUBSCRIBERS} are connected
     */
    Subscriber subscribe(String lastEventId, Map<String, ResourceState> states, SubscriberSink sink,
            Consumer<Subscriber> beat) {
        if (subscribers.size() >= MAX_SUBSCRIBERS) {
            throw new CommandRejectedException(new Problem(ProblemType.SUBSCRIBER_LIMIT, "Too many subscribers",
                "At most " + MAX_SUBSCRIBERS + " clients can follow the event stream at once", null));
        }
        List<Event> opening = switch (resume(lastEventId, states)) {
            case Resumption.Replay replay -> replay.events();
            case Resumption.Snapshot snapshot -> List.of(snapshot.event());
        };
        Subscriber subscriber = new Subscriber(sink, ticker, scheduler, subscribers::remove, beat,
            new Subscriber.Opening(opening, clock.instant()));
        subscribers.add(subscriber);
        return subscriber;
    }
}
