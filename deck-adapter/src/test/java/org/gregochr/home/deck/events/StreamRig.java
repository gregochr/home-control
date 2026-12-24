package org.gregochr.home.deck.events;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.deck.testing.FakeEventServer;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * A stream loop against a {@link FakeEventServer} on manual time. Jitter is fixed at zero, so the backoff is exactly
 * 1, 2, 4 ... seconds. {@link #reconnect} waits until the loop is parked on its backoff, so nothing races the clock.
 * The real-time timeouts are small, so a held connection or held headers fails a test in a fraction of a second.
 */
final class StreamRig implements AutoCloseable {

    static final Duration SECOND = Duration.ofSeconds(1);
    /** The deck buttons' client id: the only one whose failed commands the mirror keeps. */
    static final String CLIENT_ID = "deck";

    final FakeEventServer server;
    final ManualScheduler scheduler = new ManualScheduler();
    final ManualClock clock = scheduler.clock();
    final ParkingWaiter waiter = new ParkingWaiter(clock);
    private final Semaphore waitCalls = new Semaphore(0);
    final LivenessRegistry liveness = new LivenessRegistry();
    final List<ServiceName> announced = new CopyOnWriteArrayList<>();
    final Semaphore announcements = new Semaphore(0);
    final Mirror mirror;
    final Freshness freshness;
    final StreamLoop loop;
    final ServiceName service;
    /** When set, the mirror's listener blocks on it, as a listener that breaks the "must not block" rule would. */
    volatile CountDownLatch hold;

    /**
     * Settings whose connect and headers timeouts are {@code TestPatience.SOCKET}, so a loaded machine never turns a
     * slow answer into a failed connection; only the join timeout is {@code join} (it is waited out in real time).
     * The production manual-time settings are used for everything else.
     */
    static StreamSettings settings(Duration join, long maxEventBytes, int maxResources) {
        return build(TestPatience.SOCKET, join, maxEventBytes, maxResources);
    }

    /** As {@link #settings} but with {@code short} connect and headers timeouts, for the tests that exercise them. */
    static StreamSettings shortTimeouts(Duration shortTimeout, long maxEventBytes, int maxResources) {
        return build(shortTimeout, shortTimeout, maxEventBytes, maxResources);
    }

    private static StreamSettings build(Duration network, Duration join, long maxEventBytes, int maxResources) {
        return new StreamSettings(network, network, join, Duration.ofSeconds(45), SECOND,
            Duration.ofSeconds(30), SECOND, Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofHours(1),
            Duration.ofSeconds(120), maxEventBytes, maxResources);
    }

    /** The settings of {@link #hue}. */
    static StreamSettings hueSettings() {
        return settings(Duration.ofMillis(300), 1_048_576L, 1_000);
    }

    static StreamRig hue() throws IOException {
        return new StreamRig(ServiceName.HUE, hueSettings());
    }

    /** A Hue rig whose headers timeout is 300 ms real time, for the tests that wait it out. */
    static StreamRig hueShortHeaders() throws IOException {
        return new StreamRig(ServiceName.HUE, shortTimeouts(Duration.ofMillis(300), 1_048_576L, 1_000));
    }

    static StreamRig sonos() throws IOException {
        return new StreamRig(ServiceName.SONOS, settings(Duration.ofMillis(300), 1_048_576L, 1_000));
    }

    StreamRig(ServiceName service, StreamSettings settings) throws IOException {
        this(service, settings, UnaryOperator.identity());
    }

    /** As above, but the loop is pointed at the server's address as changed by {@code target}. */
    StreamRig(ServiceName service, StreamSettings settings, UnaryOperator<URI> target) throws IOException {
        this(service, settings, target, null, () -> { });
    }

    /**
     * The general form: {@code custom}, if not null, replaces the polling waiter (so a test can use one that never
     * times out), and {@code beforeTail} is the loop's test seam for holding the thread that ends a connection.
     */
    StreamRig(ServiceName service, StreamSettings settings, UnaryOperator<URI> target, Waiter custom,
            Runnable beforeTail) throws IOException {
        this.service = service;
        this.server = new FakeEventServer();
        this.mirror = new Mirror(service, settings.maxResources(), changed -> {
            announced.add(changed);
            announcements.release();
            holdIfAsked();
        });
        this.freshness = new Freshness(settings.freshWindow(), clock.ticker());
        this.loop = new StreamLoop(service, target.apply(server.eventsUri()), settings,
            environment(custom == null ? waiter : custom), mirror,
            freshness, CLIENT_ID, beforeTail);
    }

    /** The environment of this rig on its one ticker, with the rig's own waiter. */
    StreamEnvironment environment() {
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
    void awaitWaits(int count) throws InterruptedException {
        waitCalls.drainPermits();
        if (!waitCalls.tryAcquire(count, TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("Fewer than " + count + " more wait calls");
        }
    }

    private void holdIfAsked() {
        CountDownLatch latch = hold;
        if (latch != null) {
            try {
                latch.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Blocks until the mirror's listener has been told {@code count} more times. */
    void awaitAnnouncements(int count) throws InterruptedException {
        if (!announcements.tryAcquire(count, TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("Fewer than " + count + " announcements");
        }
    }

    /** Waits until the loop is parked on a backoff of {@code delay}, then moves the clock that far. */
    void reconnect(Duration delay) throws InterruptedException {
        waiter.awaitUntilRecorded(clock.instant().plus(delay));
        scheduler.advance(delay);
    }

    /** Waits for a condition another thread makes true. */
    static void until(String what, BooleanSupplier condition) {
        Eventually.await(what, condition);
    }

    LinkState link() {
        return freshness.link();
    }

    @Override
    public void close() throws IOException {
        loop.close();
        server.close();
    }
}
