package org.gregochr.home.platform.client.follow;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;

import org.gregochr.home.platform.client.testing.FakeEventServer;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * A stream loop against a {@link FakeEventServer} on manual time; a subclass supplies the handler. Jitter is fixed at
 * zero, so the backoff is exactly 1, 2, 4 ... seconds. {@link #reconnect} waits until the loop is parked on its
 * backoff, so nothing races the clock. The real-time timeouts are small, so a held connection or held headers fails a
 * test in a fraction of a second.
 */
public abstract class LoopBench implements AutoCloseable {

    public static final Duration SECOND = Duration.ofSeconds(1);

    public final FakeEventServer server;
    public final ManualScheduler scheduler = new ManualScheduler();
    public final ManualClock clock = scheduler.clock();
    public final ParkingWaiter waiter = new ParkingWaiter(clock);
    public final LivenessRegistry liveness = new LivenessRegistry();
    public final Semaphore announcements = new Semaphore(0);
    private final Semaphore waitCalls = new Semaphore(0);
    /** When set, whatever the handler runs afterwards blocks on it, as a listener that does not return would. */
    public volatile CountDownLatch hold;
    /** Runs each time the freshness state reads the ticker, in the reading thread, so a test can hold one. */
    public volatile Runnable onTick = () -> { };
    public Freshness freshness;
    public StreamLoop loop;

    protected LoopBench() throws IOException {
        this.server = new FakeEventServer();
    }

    /**
     * Makes the loop. {@code custom}, if not null, replaces the polling waiter (so a test can use one that never
     * times out), {@code beforeTail} is the loop's test seam for holding the thread that ends a connection, and
     * {@code start}, if not null, is the position it starts from.
     */
    protected final void follow(String service, StreamSettings settings, UnaryOperator<URI> target, Waiter custom,
            Runnable beforeTail, StreamHandler handler, StreamPosition start) {
        follow(FollowerRig.stream(service, target.apply(server.eventsUri())), settings, custom, beforeTail, handler,
            start);
    }

    /** As the other, with the caller's own stream and names. */
    protected final void follow(FollowedStream stream, StreamSettings settings, Waiter custom, Runnable beforeTail,
            StreamHandler handler, StreamPosition start) {
        freshness = new Freshness(settings.freshWindow(), () -> {
            onTick.run();
            return clock.ticker().getAsLong();
        });
        loop = new StreamLoop(stream, settings, environment(custom == null ? waiter : custom), freshness, handler,
            start, beforeTail);
    }

    /**
     * Settings whose connect and headers timeouts are {@code TestPatience.SOCKET}, so a loaded machine never turns a
     * slow answer into a failed connection; only the join timeout is {@code join} (it is waited out in real time).
     * The production manual-time settings are used for everything else.
     */
    public static StreamSettings settings(Duration join, long maxEventBytes) {
        return build(TestPatience.SOCKET, join, maxEventBytes);
    }

    /** As {@link #settings} but with {@code short} connect and headers timeouts, for the tests that exercise them. */
    public static StreamSettings shortTimeouts(Duration shortTimeout, long maxEventBytes) {
        return build(shortTimeout, shortTimeout, maxEventBytes);
    }

    private static StreamSettings build(Duration network, Duration join, long maxEventBytes) {
        return new StreamSettings(network, network, join, Duration.ofSeconds(45), SECOND,
            Duration.ofSeconds(30), SECOND, Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofHours(1),
            Duration.ofSeconds(120), maxEventBytes);
    }

    /** The usual settings: a short join, the default event size. */
    /** Settings whose join outlasts anything a test does, for the tests that need the loop's thread to have ended. */
    public static StreamSettings patientSettings() {
        return settings(TestPatience.SOCKET, 1_048_576L);
    }

    public static StreamSettings hueSettings() {
        return settings(Duration.ofMillis(300), 1_048_576L);
    }

    /** The environment of this rig on its one ticker, with the rig's own waiter. */
    public StreamEnvironment environment() {
        return environment(waiter);
    }

    private StreamEnvironment environment(Waiter use) {
        Waiter counting = (condition, deadline) -> {
            waitCalls.release();
            return use.awaitUntil(condition, deadline);
        };
        return new StreamEnvironment(clock.ticker(), scheduler, counting, new FixedRandom(0.5), liveness);
    }

    /**
     * Waits until the loop's waiter has been called {@code count} more times: each call is one more trip round a
     * wait loop, so a test that stepped the wall clock can be sure the thread looked at the stepped time before it
     * asserts that nothing happened. Calls made before this one do not count.
     */
    public void awaitWaits(int count) throws InterruptedException {
        waitCalls.drainPermits();
        if (!waitCalls.tryAcquire(count, TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("Fewer than " + count + " more wait calls");
        }
    }

    /** Counts one announcement, then blocks while {@link #hold} is set. */
    protected void told() {
        announcements.release();
        CountDownLatch latch = hold;
        if (latch != null) {
            try {
                latch.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Blocks until the handler has announced {@code count} more times. */
    public void awaitAnnouncements(int count) throws InterruptedException {
        if (!announcements.tryAcquire(count, TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("Fewer than " + count + " announcements");
        }
    }

    /** Waits until the loop is parked on a backoff of {@code delay}, then moves the clock that far. */
    public void reconnect(Duration delay) throws InterruptedException {
        waiter.awaitUntilRecorded(clock.instant().plus(delay));
        scheduler.advance(delay);
    }

    /** Waits for a condition another thread makes true. */
    public static void until(String what, BooleanSupplier condition) {
        Eventually.await(what, condition);
    }

    public LinkState link() {
        return freshness.link();
    }

    @Override
    public void close() throws IOException {
        loop.close();
        server.close();
    }
}
