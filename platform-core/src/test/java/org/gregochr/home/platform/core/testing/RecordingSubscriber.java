package org.gregochr.home.platform.core.testing;

import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Instant;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.SubscriberSink;

/**
 * A {@link SubscriberSink} that records what it is given, in order, and can be told to block or to fail so tests
 * can make a subscriber stall or break. It is thread-safe: the subscriber's sender thread writes to it while the
 * test thread reads.
 */
public final class RecordingSubscriber implements SubscriberSink {

    /** What {@link #delivered()} holds in place of a heartbeat. */
    public static final String HEARTBEAT = "heartbeat";

    private final List<Object> delivered = new CopyOnWriteArrayList<>();
    private final List<Instant> heartbeatTimes = new CopyOnWriteArrayList<>();
    private final AtomicInteger closeCalls = new AtomicInteger();
    private volatile CountDownLatch gate = new CountDownLatch(0);
    private volatile CountDownLatch entered = new CountDownLatch(1);
    private volatile boolean failing;
    private volatile Runnable onClose = () -> { };

    /**
     * Makes every later delivery block until {@link #release()}. It gives up after 30 s so a broken test cannot
     * hang the build.
     */
    public void hold() {
        gate = new CountDownLatch(1);
    }

    /** Lets blocked deliveries go, and later ones pass straight through. */
    public void release() {
        gate.countDown();
    }

    /**
     * Makes every later delivery fail with an {@link IOException}, as a disconnected client does.
     *
     * @param fail whether deliveries fail
     */
    public void failSends(boolean fail) {
        failing = fail;
    }

    /**
     * Sets what runs when the sink is closed, on the closing thread, before the close is recorded.
     *
     * @param hook the action
     */
    public void onClose(Runnable hook) {
        onClose = hook;
    }

    /**
     * Waits until a delivery has started, which with {@link #hold()} means the sender is blocked in it.
     *
     * @return {@code true} if a delivery started within the patience
     * @throws InterruptedException if the waiting thread is interrupted
     */
    public boolean awaitDeliveryStarted() throws InterruptedException {
        return entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS);
    }

    /**
     * Returns everything delivered so far, in delivery order: {@link Event}s and {@link #HEARTBEAT} markers.
     *
     * @return a copy of the deliveries
     */
    public List<Object> delivered() {
        return new ArrayList<>(delivered);
    }

    /**
     * Returns the events delivered so far, in delivery order, without heartbeats.
     *
     * @return the events
     */
    public List<Event> events() {
        return delivered.stream().filter(Event.class::isInstance).map(Event.class::cast).toList();
    }

    /**
     * Returns how many heartbeats have been delivered so far.
     *
     * @return the count
     */
    public long heartbeats() {
        return delivered.stream().filter(HEARTBEAT::equals).count();
    }

    /**
     * Returns the time each delivered heartbeat said, in delivery order.
     *
     * @return a copy of the times
     */
    public List<Instant> heartbeatTimes() {
        return List.copyOf(heartbeatTimes);
    }

    /**
     * Returns how many times {@link #close()} ran.
     *
     * @return the count
     */
    public int closeCalls() {
        return closeCalls.get();
    }

    @Override
    public void send(Event event) throws IOException {
        pass();
        delivered.add(event);
    }

    @Override
    public void sendHeartbeat(Instant at) throws IOException {
        pass();
        heartbeatTimes.add(at);
        delivered.add(HEARTBEAT);
    }

    @Override
    public void close() {
        onClose.run();
        closeCalls.incrementAndGet();
    }

    private void pass() throws IOException {
        entered.countDown();
        try {
            if (!gate.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)) {
                throw new IOException(
                    "RecordingSubscriber was held for more than " + TestPatience.SOCKET_SECONDS + " s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while held", e);
        }
        if (failing) {
            throw new IOException("client gone");
        }
    }
}
