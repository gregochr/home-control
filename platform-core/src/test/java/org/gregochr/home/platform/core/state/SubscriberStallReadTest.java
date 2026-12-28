package org.gregochr.home.platform.core.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Instant;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The stall check reads one value, so it cannot see half of one delivery and half of another. The tests put the
 * seam where a torn read would happen: the check's own read of the ticker.
 */
class SubscriberStallReadTest {

    private static final long LIMIT_NANOS = Duration.ofSeconds(Subscriber.STALL_LIMIT_SECONDS).toNanos();

    private final ManualScheduler scheduler = new ManualScheduler();
    private final GatedSink sink = new GatedSink();
    private final List<Subscriber> released = new ArrayList<>();
    private final AtomicLong now = new AtomicLong();
    private final Thread checker = Thread.currentThread();
    private final AtomicReference<Runnable> betweenReads = new AtomicReference<>();

    @AfterEach
    void releaseAnyHeldSink() {
        sink.release();
    }

    /** A sink that blocks every send until released, and remembers the sender thread. */
    private static final class GatedSink implements SubscriberSink {
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch gate = new CountDownLatch(1);
        private final AtomicBoolean returned = new AtomicBoolean();
        private volatile Thread sender;

        @Override
        public void send(Event event) throws IOException {
            sender = Thread.currentThread();
            entered.countDown();
            try {
                if (!gate.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS)) {
                    throw new IOException("held too long");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            returned.set(true);
        }

        @Override
        public void sendHeartbeat(Instant at) {
            // not used
        }

        @Override
        public void close() {
            // not used
        }

        void release() {
            gate.countDown();
        }
    }

    private long read() {
        Runnable hook = Thread.currentThread() == checker ? betweenReads.getAndSet(null) : null;
        if (hook != null) {
            hook.run();
        }
        return now.get();
    }

    private Subscriber stalledSubscriber() throws InterruptedException {
        Subscriber subscriber = new Subscriber(sink, this::read, scheduler, released::add, one -> { },
            new Subscriber.Opening(List.of(), scheduler.clock().instant()));
        subscriber.start();
        subscriber.offer(TestData.stateEvent(1, "a"));
        assertThat(sink.entered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        return subscriber;
    }

    private void finishTheDeliveryAndWaitUntilTheSenderIsIdle() {
        sink.release();
        await().atMost(PATIENCE).until(() -> sink.returned.get() && sink.sender.getState() == Thread.State.WAITING);
    }

    @Test
    void aDeliveryThatEndsWhileTheCheckReadsTheTickerDoesNotCloseAnIdleSubscriber() throws InterruptedException {
        Subscriber subscriber = stalledSubscriber();
        now.set(LIMIT_NANOS + 1);
        betweenReads.set(this::finishTheDeliveryAndWaitUntilTheSenderIsIdle);

        scheduler.advance(Duration.ofSeconds(1));

        assertThat(betweenReads.get()).as("the check read the ticker").isNull();
        assertThat(subscriber.isClosed()).isFalse();
        assertThat(released).isEmpty();
    }

    @Test
    void aStartTickEqualToTheIdleMarkerStillTimesTheStall() throws InterruptedException {
        now.set(Long.MIN_VALUE);
        Subscriber subscriber = stalledSubscriber();

        now.set(Long.MIN_VALUE + LIMIT_NANOS + 1);
        scheduler.advance(Duration.ofSeconds(1));

        assertThat(subscriber.isClosed()).isTrue();
        assertThat(released).containsExactly(subscriber);
    }
}
