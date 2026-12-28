package org.gregochr.home.platform.core.state;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * The in-memory state of every resource of one service, and the source of its events.
 *
 * <p>One global lock guards the states, the sequence numbers, the event ring and every subscriber's registration.
 * An update that leaves a resource's state equal emits nothing (Sonos repeats radio metadata every 10 s). Every
 * event gets its {@code seq} and enters the ring and the subscribers' queues under that lock, so {@code seq} order
 * is delivery order.
 *
 * <p><strong>Callers must follow docs/STEP-2.md "Concurrency rules".</strong> The lock order is a resource's queue
 * lock first, then this lock, never the reverse. Nothing that holds this lock may call out, and this class never
 * does: under the lock it only appends to the ring and to subscriber queues, and delivery runs on each
 * subscriber's own sender thread. The functions passed to {@link #update} run under the lock, so they must be
 * pure and non-blocking: no locks, no I/O, no calls into queues or service code.
 */
public final class StateStore {

    private final ReentrantLock lock = new ReentrantLock();
    private final ResourceKey service;
    private final Map<ResourceId, ResourceState> states = new HashMap<>();
    private final EventLog log;

    /**
     * Creates a store with a random epoch.
     *
     * @param service the service this store belongs to
     * @param clock stamps the events
     * @param scheduler runs the subscribers' stall checks and heartbeats
     */
    public StateStore(ResourceKey service, Clock clock, Scheduler scheduler) {
        this(service, clock, scheduler, UUID.randomUUID());
    }

    /**
     * Creates a store with a given epoch.
     *
     * @param service the service this store belongs to
     * @param clock stamps the events
     * @param scheduler runs the subscribers' stall checks and heartbeats
     * @param epoch identifies this run of the service; it must change on every restart
     */
    public StateStore(ResourceKey service, Clock clock, Scheduler scheduler, UUID epoch) {
        this(service, clock, Ticker.forClock(Objects.requireNonNull(clock, "clock")), scheduler, epoch);
    }

    /**
     * Creates a store with a given epoch and a given monotonic ticker for the subscribers' stall checks.
     *
     * @param service the service this store belongs to
     * @param clock stamps the events, as a wall-clock time for people
     * @param ticker the monotonic source (nanoseconds) that times stalled deliveries
     * @param scheduler runs the subscribers' stall checks and heartbeats
     * @param epoch identifies this run of the service; it must change on every restart
     */
    public StateStore(ResourceKey service, Clock clock, LongSupplier ticker, Scheduler scheduler, UUID epoch) {
        this.service = Objects.requireNonNull(service, "service");
        this.log = new EventLog(service, Objects.requireNonNull(clock, "clock"),
            Objects.requireNonNull(ticker, "ticker"), Objects.requireNonNull(scheduler, "scheduler"),
            Objects.requireNonNull(epoch, "epoch"));
    }

    /**
     * Changes one resource's state, and emits a {@code state} event if the new state differs from the old, or if
     * the resource was not in the store before: its first appearance is always announced, even as
     * {@link ResourceState#EMPTY}, so a client that is already following the stream learns of a resource that is
     * registered later. A resource nothing is known about starts as {@link ResourceState#EMPTY}.
     *
     * <p>{@code change} runs under the store's lock: it must be a pure, non-blocking function of its argument
     * (see the class Javadoc and docs/STEP-2.md "Concurrency rules").
     *
     * @param id the resource, which must belong to this store's service
     * @param change computes the new state from the current one
     * @return the new state
     * @throws IllegalArgumentException if {@code id} belongs to another service
     * @throws NullPointerException if {@code change} returns null
     */
    public ResourceState update(ResourceId id, UnaryOperator<ResourceState> change) {
        checkOwn(id);
        lock.lock();
        try {
            ResourceState before = states.getOrDefault(id, ResourceState.EMPTY);
            ResourceState after = Objects.requireNonNull(change.apply(before), "new state");
            boolean first = states.put(id, after) == null;
            if (first || !after.equals(before)) {
                log.append(EventType.STATE, id.path(), after);
            }
            return after;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the current state of a resource.
     *
     * @param id the resource
     * @return its state, or {@link ResourceState#EMPTY} if nothing is known
     */
    public ResourceState get(ResourceId id) {
        lock.lock();
        try {
            return states.getOrDefault(id, ResourceState.EMPTY);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns the state of every resource, keyed by path and in path order, for {@code GET /v1/state}.
     *
     * @return a copy of the states
     */
    public Map<String, ResourceState> snapshot() {
        Map<String, ResourceState> copy = new TreeMap<>();
        lock.lock();
        try {
            states.forEach((id, state) -> copy.put(id.path(), state));
        } finally {
            lock.unlock();
        }
        return copy;
    }

    /**
     * Emits a {@code command} event carrying a command's final outcome.
     *
     * @param id the resource the command ran against
     * @param data the outcome
     */
    public void publishCommand(ResourceId id, CommandEventData data) {
        publish(id, EventType.COMMAND, data);
    }

    /**
     * Emits an {@code occurrence} event: something that happened and must not be merged, such as a doorbell ring.
     *
     * @param id the resource it happened to
     * @param data a service-defined payload
     */
    public void publishOccurrence(ResourceId id, Object data) {
        publish(id, EventType.OCCURRENCE, data);
    }

    private void publish(ResourceId id, EventType type, Object data) {
        checkOwn(id);
        lock.lock();
        try {
            log.append(type, id.path(), data);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Registers an event subscriber and starts its sender. Under one hold of the lock it takes the snapshot (or the
     * replay) and registers the subscriber, so no change falls between them. The stream opens with the snapshot or
     * the replay, then carries every later event in {@code seq} order.
     *
     * @param lastEventId the client's {@code Last-Event-ID} ({@code <epoch>-<seq>}), or null
     * @param sink where the subscriber delivers
     * @return the subscriber; close it when the client goes away
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException with {@code subscriber-limit} for
     *     the 33rd subscriber
     */
    public Subscriber subscribe(String lastEventId, SubscriberSink sink) {
        Subscriber subscriber;
        lock.lock();
        try {
            Map<String, ResourceState> snapshot = new HashMap<>();
            states.forEach((id, state) -> snapshot.put(id.path(), state));
            subscriber = log.subscribe(lastEventId, snapshot, Objects.requireNonNull(sink, "sink"),
                this::heartbeat);
        } finally {
            lock.unlock();
        }
        subscriber.start();
        return subscriber;
    }

    /** A heartbeat takes its time and its place in the queue under the lock that does both for events. */
    private void heartbeat(Subscriber subscriber) {
        lock.lock();
        try {
            log.heartbeat(subscriber);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns how many subscribers are connected.
     *
     * @return the number of occupied slots
     */
    public int subscriberCount() {
        return log.subscriberCount();
    }

    /**
     * Returns this run's epoch.
     *
     * @return the epoch, a UUID string
     */
    public String epoch() {
        return log.epoch();
    }

    /**
     * Returns the {@code seq} of the latest event.
     *
     * @return the latest {@code seq}, or 0 before the first event
     */
    public long seq() {
        lock.lock();
        try {
            return log.seq();
        } finally {
            lock.unlock();
        }
    }

    private void checkOwn(ResourceId id) {
        if (!service.equals(id.service())) {
            throw new IllegalArgumentException("Resource " + id.identity() + " does not belong to service "
                + service);
        }
    }
}
