package org.gregochr.home.platform.core.state;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One client of {@code GET /v1/events}: a single ordered queue of at most {@value #QUEUE_CAPACITY} entries, drained
 * by the subscriber's own sender thread into a {@link SubscriberSink}.
 *
 * <p>Producers (the {@link StateStore}, under its lock) only append to the queue, which takes this subscriber's
 * short lock and never calls the sink. A new {@code state} event removes that resource's pending {@code state}
 * event and goes to the tail, so the queue stays in {@code seq} order. Heartbeats go through the same queue, so the
 * sender is the only writer to the sink.
 *
 * <p>Every stream opens with its snapshot or replay and then one heartbeat, at once, not a period later. A web
 * server may send the response headers only with the first thing written, so without it a resume that missed nothing
 * would look unanswered for {@value #HEARTBEAT_PERIOD_SECONDS} seconds. It comes after the replay, never before,
 * because a client may take the first heartbeat of a resumed stream to mean it has caught up.
 *
 * <p>The subscriber closes itself when its queue is full, when the sink fails, and when one delivery has blocked
 * for {@value #STALL_LIMIT_SECONDS} seconds. Closing releases the subscriber's slot first, and then closes the
 * sink on a separate virtual thread, never from a lock holder or the scheduler, because closing can block behind
 * a stalled write.
 */
public final class Subscriber {

    /** The most entries one subscriber's queue holds. */
    public static final int QUEUE_CAPACITY = 256;

    /** How long one delivery may block before the subscriber is closed, in seconds. */
    public static final long STALL_LIMIT_SECONDS = 30;

    /** How often a heartbeat is queued, in seconds. */
    public static final long HEARTBEAT_PERIOD_SECONDS = 15;

    private static final Logger LOG = LoggerFactory.getLogger(Subscriber.class);
    private static final long STALL_LIMIT_NANOS = Duration.ofSeconds(STALL_LIMIT_SECONDS).toNanos();
    /** What {@code sendStartedTick} holds while no delivery is in progress. */
    private static final long IDLE = Long.MIN_VALUE;
    private static final Duration STALL_CHECK_PERIOD = Duration.ofSeconds(1);
    private static final Duration HEARTBEAT_PERIOD = Duration.ofSeconds(HEARTBEAT_PERIOD_SECONDS);

    /** One queue entry. */
    sealed interface Entry {
    }

    /** An event waiting for delivery. */
    record EventEntry(Event event) implements Entry {
    }

    /** A heartbeat waiting for delivery. */
    record HeartbeatEntry() implements Entry {
    }

    private final SubscriberSink sink;
    private final LongSupplier ticker;
    private final Scheduler scheduler;
    private final Consumer<Subscriber> onClose;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition ready = lock.newCondition();
    private final ArrayDeque<Entry> initial = new ArrayDeque<>();
    private final ArrayDeque<Entry> queue = new ArrayDeque<>();
    private final List<ScheduledHandle> timers = new ArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    /** The tick the delivery in progress started at, or {@link #IDLE} between deliveries: one value, one read. */
    private volatile long sendStartedTick = IDLE;

    /**
     * Creates a subscriber whose stall check runs on a monotonic ticker, so a step of the wall clock cannot close
     * a healthy stream or keep a stalled one open.
     *
     * @param sink where events are delivered
     * @param ticker the monotonic source (nanoseconds) for stall detection
     * @param scheduler runs the stall check and the heartbeat
     * @param onClose releases this subscriber's slot; it runs first when the subscriber closes
     * @param opening the events that open the stream; they are delivered first and do not count toward the
     *     queue's capacity
     */
    Subscriber(SubscriberSink sink, LongSupplier ticker, Scheduler scheduler, Consumer<Subscriber> onClose,
            List<Event> opening) {
        this.sink = Objects.requireNonNull(sink, "sink");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.onClose = Objects.requireNonNull(onClose, "onClose");
        opening.forEach(event -> initial.addLast(new EventEntry(event)));
    }

    /**
     * Queues the opening heartbeat behind the opening events, then starts the sender thread, the stall check and the
     * periodic heartbeat. Does nothing if already closed.
     */
    void start() {
        lock.lock();
        try {
            if (closed.get()) {
                return;
            }
            // Behind the snapshot or replay and ahead of every live event, and like them not counted in the capacity.
            initial.addLast(new HeartbeatEntry());
            timers.add(scheduler.scheduleAtFixedRate(this::checkStall, STALL_CHECK_PERIOD, STALL_CHECK_PERIOD));
            timers.add(scheduler.scheduleAtFixedRate(this::heartbeat, HEARTBEAT_PERIOD, HEARTBEAT_PERIOD));
            Thread.ofVirtual().name("event-subscriber").start(this::runSender);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Appends an event to the queue. It never blocks and never calls the sink, so the state store may call it
     * while holding its lock.
     *
     * @param event the event; a {@code state} event replaces this resource's pending {@code state} event
     */
    void offer(Event event) {
        append(new EventEntry(event), event.type() == EventType.STATE ? event.resource() : null);
    }

    /** Appends a heartbeat to the queue, behind every event already queued. */
    void heartbeat() {
        append(new HeartbeatEntry(), null);
    }

    private void append(Entry entry, String stateResource) {
        boolean full;
        lock.lock();
        try {
            if (closed.get()) {
                return;
            }
            if (stateResource != null) {
                queue.removeIf(queued -> isStateOf(queued, stateResource));
            }
            full = queue.size() >= QUEUE_CAPACITY;
            if (!full) {
                queue.addLast(entry);
                ready.signal();
            }
        } finally {
            lock.unlock();
        }
        if (full) {
            close();
        }
    }

    private static boolean isStateOf(Entry entry, String resource) {
        return entry instanceof EventEntry queued
            && queued.event().type() == EventType.STATE
            && queued.event().resource().equals(resource);
    }

    /**
     * Closes this subscriber: releases its slot, stops its timers and the sender, and closes the sink on a
     * separate virtual thread. Calling it again does nothing.
     */
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        onClose.accept(this);
        lock.lock();
        try {
            timers.forEach(ScheduledHandle::cancel);
            timers.clear();
            initial.clear();
            queue.clear();
            ready.signalAll();
        } finally {
            lock.unlock();
        }
        Thread.ofVirtual().name("event-subscriber-close").start(this::closeSink);
    }

    /**
     * Tells whether the subscriber has closed.
     *
     * @return {@code true} once {@link #close()} has run, whoever called it
     */
    public boolean isClosed() {
        return closed.get();
    }

    private void closeSink() {
        try {
            sink.close();
        } catch (RuntimeException e) {
            LOG.warn("Closing an event subscriber's sink failed", e);
        }
    }

    private void checkStall() {
        // The ticker is read first and the start tick once, so a delivery that ends or starts in between can only
        // make the check see idle or a negative wait, never a stale start tick paired with a finished delivery.
        long now = ticker.getAsLong();
        long started = sendStartedTick;
        if (started != IDLE && now - started >= STALL_LIMIT_NANOS) {
            LOG.warn("Closing an event subscriber blocked for {} s", STALL_LIMIT_SECONDS);
            close();
        }
    }

    private void runSender() {
        Entry next = take();
        while (next != null) {
            long started = ticker.getAsLong();
            // A tick equal to the marker is shifted by 1 ns, so it cannot read as idle.
            sendStartedTick = started == IDLE ? started + 1 : started;
            try {
                deliver(next);
            } catch (IOException | RuntimeException e) {
                LOG.debug("Closing an event subscriber after a failed delivery", e);
                close();
                return;
            } finally {
                sendStartedTick = IDLE;
            }
            next = take();
        }
    }

    private void deliver(Entry entry) throws IOException {
        switch (entry) {
            case EventEntry queued -> sink.send(queued.event());
            case HeartbeatEntry ignored -> sink.sendHeartbeat();
        }
    }

    private Entry take() {
        lock.lock();
        try {
            while (!closed.get() && initial.isEmpty() && queue.isEmpty()) {
                ready.awaitUninterruptibly();
            }
            if (closed.get()) {
                return null;
            }
            return initial.isEmpty() ? queue.removeFirst() : initial.removeFirst();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns a copy of the queued entries, oldest first, for tests.
     *
     * @return the entries not yet taken by the sender
     */
    List<Entry> pending() {
        lock.lock();
        try {
            return List.copyOf(queue);
        } finally {
            lock.unlock();
        }
    }
}
