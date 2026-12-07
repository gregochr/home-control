package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.BlockingWaiter;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BridgeLimiterTest {

    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final Duration TENTH = Duration.ofMillis(100);
    private static final Instant FAR = Instant.parse("2030-01-01T00:00:00Z");

    private final ManualClock clock = new ManualClock();
    private final ParkingWaiter waiter = new ParkingWaiter(clock);
    private final BridgeLimiter limiter = BridgeLimiter.standard(clock, waiter);
    private final List<Instant> grants = Collections.synchronizedList(new ArrayList<>());
    private ExecutorService executor;

    @BeforeEach
    void startExecutor() {
        executor = Executors.newVirtualThreadPerTaskExecutor();
    }

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    private Future<Boolean> acquire(CallClass callClass, Instant deadline) {
        return executor.submit(() -> {
            boolean granted = limiter.acquire(callClass, deadline);
            if (granted) {
                grants.add(clock.instant());
            }
            return granted;
        });
    }

    private static boolean done(Future<Boolean> future) throws Exception {
        return future.get(TestPatience.SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void anIdleLimiterGrantsAtOnce() throws Exception {
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();
        assertThat(waiter.entries()).isZero();
    }

    @Test
    void anIdleLimiterGrantsNoBurstEvenAfterALongIdle() throws Exception {
        clock.advance(Duration.ofHours(1));
        Instant granted = clock.instant();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();

        Future<Boolean> second = acquire(CallClass.GROUP, FAR);
        waiter.awaitEntries(1);

        assertThat(waiter.untils()).containsExactly(granted.plus(SECOND));
    }

    @Test
    void groupCallsGoOutAtMostOncePerSecond() throws Exception {
        Instant first = clock.instant();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();

        Future<Boolean> second = acquire(CallClass.GROUP, FAR);
        waiter.awaitEntries(1);
        assertThat(waiter.untils()).containsExactly(first.plus(SECOND));

        clock.advance(SECOND.minusMillis(1));
        clock.advance(Duration.ofMillis(1));
        assertThat(done(second)).isTrue();
        assertThat(grants).containsExactly(first.plus(SECOND));
    }

    @Test
    void lightCallsGoOutAtMostTenPerSecond() throws Exception {
        Instant first = clock.instant();
        assertThat(limiter.acquire(CallClass.LIGHT, FAR)).isTrue();

        Future<Boolean> second = acquire(CallClass.LIGHT, FAR);
        waiter.awaitEntries(1);
        assertThat(waiter.untils()).containsExactly(first.plus(TENTH));

        clock.advance(TENTH);
        assertThat(done(second)).isTrue();
    }

    @Test
    void afterAGroupCallALightCallWaitsOneSecond() throws Exception {
        Instant first = clock.instant();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();

        Future<Boolean> light = acquire(CallClass.LIGHT, FAR);
        waiter.awaitEntries(1);
        assertThat(waiter.untils()).containsExactly(first.plus(SECOND));

        clock.advance(SECOND);
        assertThat(done(light)).isTrue();
    }

    @Test
    void afterALightCallAGroupCallWaitsOneHundredMilliseconds() throws Exception {
        Instant first = clock.instant();
        assertThat(limiter.acquire(CallClass.LIGHT, FAR)).isTrue();

        Future<Boolean> group = acquire(CallClass.GROUP, FAR);
        waiter.awaitEntries(1);
        assertThat(waiter.untils()).containsExactly(first.plus(TENTH));

        clock.advance(TENTH);
        assertThat(done(group)).isTrue();
    }

    @Test
    void waitersAreServedInTheOrderTheyTookATicket() throws Exception {
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();
        List<Integer> served = Collections.synchronizedList(new ArrayList<>());
        List<Future<Boolean>> futures = new ArrayList<>();
        for (int caller = 1; caller <= 5; caller++) {
            int number = caller;
            futures.add(executor.submit(() -> {
                boolean granted = limiter.acquire(CallClass.GROUP, FAR);
                served.add(number);
                return granted;
            }));
            waiter.awaitParked(caller);
        }

        for (int round = 1; round <= 5; round++) {
            clock.advance(SECOND);
            int expected = round;
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(20))
                .until(() -> served.size() >= expected);
        }

        for (Future<Boolean> future : futures) {
            assertThat(done(future)).isTrue();
        }
        assertThat(served).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void aWaiterWhoseDeadlinePassesLeavesAndTheNextOneProceeds() throws Exception {
        Instant start = clock.instant();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();
        Future<Boolean> impatient = acquire(CallClass.GROUP, start.plusMillis(500));
        waiter.awaitParked(1);
        Future<Boolean> patient = acquire(CallClass.GROUP, FAR);
        waiter.awaitParked(2);

        clock.advance(Duration.ofMillis(500));
        assertThat(done(impatient)).isFalse();
        clock.advance(Duration.ofMillis(500));

        assertThat(done(patient)).isTrue();
    }

    @Test
    void aDeadlineThatIsAlreadyPastFailsWithoutWaitingOrTakingTheSlot() throws Exception {
        Instant start = clock.instant();

        assertThat(limiter.acquire(CallClass.GROUP, start)).isFalse();
        assertThat(limiter.acquire(CallClass.GROUP, start.minusSeconds(1))).isFalse();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();
    }

    @Test
    void aWaiterReadyAtItsDeadlineStillFailsBecauseTheDeadlineCameFirst() throws Exception {
        Instant start = clock.instant();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();
        Future<Boolean> exact = acquire(CallClass.GROUP, start.plus(SECOND));
        waiter.awaitParked(1);

        clock.advance(SECOND);

        assertThat(done(exact)).isFalse();
    }

    @Test
    void aWaiterThatIsFirstInLineWaitsOnlyUntilItsDeadlineWhenThatComesFirst() throws Exception {
        Instant start = clock.instant();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();

        Future<Boolean> waiting = acquire(CallClass.GROUP, start.plusMillis(300));
        waiter.awaitEntries(1);

        assertThat(waiter.untils()).containsExactly(start.plusMillis(300));
        clock.advance(Duration.ofMillis(300));
        assertThat(done(waiting)).isFalse();
    }

    @Test
    void aWaiterBehindTheFirstWaitsUntilItsOwnDeadline() throws Exception {
        Instant start = clock.instant();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();
        acquire(CallClass.GROUP, FAR);
        waiter.awaitParked(1);

        Future<Boolean> behind = acquire(CallClass.GROUP, start.plusMillis(400));
        waiter.awaitParked(2);

        assertThat(waiter.untils()).contains(start.plusMillis(400));
        clock.advance(Duration.ofMillis(400));
        assertThat(done(behind)).isFalse();
    }

    @Test
    void anInterruptedWaiterLeavesTheLineAndNothingHangs() throws Exception {
        Instant start = clock.instant();
        assertThat(limiter.acquire(CallClass.GROUP, FAR)).isTrue();
        CompletableFuture<Boolean> interruptedCaller = new CompletableFuture<>();
        Thread caller = Thread.ofVirtual().start(() -> {
            try {
                interruptedCaller.complete(limiter.acquire(CallClass.GROUP, FAR));
            } catch (InterruptedException e) {
                interruptedCaller.completeExceptionally(e);
            }
        });
        waiter.awaitParked(1);
        Future<Boolean> behind = acquire(CallClass.GROUP, FAR);
        waiter.awaitParked(2);

        caller.interrupt();

        try {
            interruptedCaller.get(TestPatience.SECONDS, TimeUnit.SECONDS);
            throw new AssertionError("The interrupted caller was granted");
        } catch (ExecutionException e) {
            assertThat(e.getCause()).isInstanceOf(InterruptedException.class);
        }
        clock.advance(SECOND);
        assertThat(done(behind)).isTrue();
        assertThat(clock.instant()).isEqualTo(start.plus(SECOND));
    }

    @Test
    void aCallerThatLeavesTheLineWakesTheOnesBehindIt() throws Exception {
        BlockingWaiter blocking = new BlockingWaiter();
        BridgeLimiter own = BridgeLimiter.standard(clock, blocking);
        assertThat(own.acquire(CallClass.GROUP, FAR)).isTrue();
        Future<Boolean> leaver = executor.submit(() -> own.acquire(CallClass.LIGHT, FAR));
        blocking.awaitWaits(1);
        Future<Boolean> behind = executor.submit(() -> own.acquire(CallClass.LIGHT, FAR));
        blocking.awaitWaits(2);
        clock.advance(SECOND);

        leaver.cancel(true);

        assertThat(done(behind)).isTrue();
    }

    @Test
    void aWaiterIsNotGrantedBeforeItsTurnEvenIfTheTimeHasCome() throws Exception {
        Instant start = clock.instant();
        assertThat(limiter.acquire(CallClass.LIGHT, FAR)).isTrue();
        Future<Boolean> first = acquire(CallClass.GROUP, FAR);
        waiter.awaitParked(1);
        Future<Boolean> second = acquire(CallClass.LIGHT, FAR);
        waiter.awaitParked(2);

        clock.advance(Duration.ofMillis(100));
        assertThat(done(first)).isTrue();

        clock.advance(SECOND);
        assertThat(done(second)).isTrue();
        assertThat(grants).containsExactly(start.plus(TENTH), start.plus(TENTH).plus(SECOND));
    }

    @Test
    void aSeededRandomRunNeverGrantsTwoCallsCloserThanTheFirstOnesSpacing() throws Exception {
        ManualClock manual = new ManualClock();
        BridgeLimiter seeded = BridgeLimiter.standard(manual, new AdvancingWaiter(manual));
        Random random = new Random(20261206L);
        Instant previous = null;
        Duration previousSpacing = Duration.ZERO;

        for (int call = 0; call < 1_000; call++) {
            manual.advance(Duration.ofMillis(random.nextInt(1_500)));
            CallClass callClass = random.nextBoolean() ? CallClass.GROUP : CallClass.LIGHT;
            assertThat(seeded.acquire(callClass, FAR)).isTrue();
            Instant now = manual.instant();
            if (previous != null) {
                assertThat(Duration.between(previous, now)).isGreaterThanOrEqualTo(previousSpacing);
            }
            previous = now;
            previousSpacing = callClass == CallClass.GROUP ? SECOND : TENTH;
        }
    }

    @Test
    void theSpacingsAreConstructorParameters() throws Exception {
        BridgeLimiter custom = new BridgeLimiter(clock, waiter, Duration.ofMillis(30), Duration.ofMillis(7));
        Instant first = clock.instant();
        assertThat(custom.acquire(CallClass.GROUP, FAR)).isTrue();

        Future<Boolean> next = executor.submit(() -> custom.acquire(CallClass.LIGHT, FAR));
        waiter.awaitEntries(1);

        assertThat(waiter.untils()).containsExactly(first.plusMillis(30));
        clock.advance(Duration.ofMillis(30));
        assertThat(done(next)).isTrue();
    }
}
