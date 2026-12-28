package org.gregochr.home.deck.companion;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.deck.testing.FakeCompanion;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * A pusher against a {@link FakeCompanion} on manual time. The wall clock is coupled to a manual ticker, so a test
 * can step the wall clock either way while the monotonic time moves only forwards; jitter is fixed at zero, so the
 * backoff is exactly 1, 2, 4 seconds. A test sees the worker parked on a wait (the {@link ParkingWaiter} records
 * it) before it moves the clock, and {@link #settle} proves the worker has looked again, so "nothing was sent yet"
 * is asserted after the worker has had every chance to send.
 */
final class PusherRig implements AutoCloseable {

    static final Duration SPACING = Duration.ofMillis(50);
    static final Set<String> NAMES = Set.of("a", "b", "c", "d", "hue_link", "sonos_link");

    final ManualScheduler scheduler = new ManualScheduler();
    final ManualClock clock = scheduler.clock();
    final ParkingWaiter waiter;
    final FakeCompanion companion = new FakeCompanion();
    final LivenessRegistry liveness = new LivenessRegistry();
    final Pusher pusher;

    static final OrderedSet SET = new OrderedSet(List.of("a", "b"), "c");

    PusherRig() {
        this(PusherSettings.defaults(Duration.ofSeconds(60)), null);
    }

    /** A rig whose pusher calls {@code custom} instead of the fake, if that is not null. */
    PusherRig(PusherSettings settings, CompanionApi custom) {
        this(List.of(), settings, custom);
    }

    /** A rig with ordered sets among its variables. */
    PusherRig(List<OrderedSet> sets, PusherSettings settings, CompanionApi custom) {
        this(NAMES, sets, settings, custom);
    }

    PusherRig(Set<String> names, List<OrderedSet> sets, PusherSettings settings, CompanionApi custom) {
        clock.coupleTicker(new ManualTicker());
        waiter = new ParkingWaiter(clock);
        pusher = new Pusher(names, sets, custom == null ? companion : custom, settings, new Pusher.Environment(
            clock.ticker(), waiter, new FixedRandom(0.5), scheduler, liveness));
    }

    PusherRig started() {
        pusher.start();
        return this;
    }

    Instant after(Duration length) {
        return clock.instant().plus(length);
    }

    /** Waits until the worker has gone round its loop at least twice more, so it has looked at everything. */
    void settle() {
        long before = pusher.rounds();
        Eventually.await("the worker to look again", () -> pusher.rounds() >= before + 2);
    }

    /** Waits until the worker is parked until {@code moment}, then moves the clock there. */
    void advanceTo(Instant moment) throws InterruptedException {
        waiter.awaitUntilRecorded(moment);
        scheduler.advance(Duration.between(clock.instant(), moment));
    }

    /** Moves the clock to the moment the 50 ms spacing after the latest request is over. */
    void advanceToNextCall() {
        try {
            advanceTo(clock.instant().plus(SPACING));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /** Waits for a push to be confirmed, so the next offer is judged against what Companion now holds. */
    void awaitStatus(String name, PushStatus status) {
        Eventually.await(name + " to be " + status, () -> pusher.status(name) == status);
    }

    /** Runs a call on a thread of its own, so a blocked call can never starve a shared pool. */
    static CompletableFuture<Void> async(Runnable call) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread.ofPlatform().daemon().name("pusher-test-caller").start(() -> {
            try {
                call.run();
                result.complete(null);
            } catch (RuntimeException | Error e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    /** Runs a call on another thread and waits for it for as long as a network wait may take. */
    static void within(Runnable call) throws InterruptedException, ExecutionException, TimeoutException {
        async(call).get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
    }

    /** Offers one value. */
    void offer(String name, String value) {
        pusher.offer(Map.of(name, value));
    }

    @Override
    public void close() {
        pusher.shutdown(Map.of());
    }
}
