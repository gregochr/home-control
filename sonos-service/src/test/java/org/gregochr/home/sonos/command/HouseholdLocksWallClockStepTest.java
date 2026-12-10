package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A step of the wall clock changes no lock wait. The timed waits of T, C and V are measured on the monotonic ticker
 * the deadline carries (a manual one here, coupled to the clock so that {@code advance} moves both and
 * {@code jumpTo} moves only the wall clock), and the lock is really waited for, so these tests hold the lock on
 * another thread and read what the waiter does, never how long it took.
 */
class HouseholdLocksWallClockStepTest {

    private static final PlayerId P1 = FakeIds.player(1);
    private static final Duration HOUR = Duration.ofHours(1);

    /** Which lock the contended wait is for, and how another thread holds it so that the wait must queue. */
    private enum Kind {
        COORDINATOR, VOLUME, TOPOLOGY_READ, TOPOLOGY_WRITE, WRITE_THEN_READ
    }

    private final ManualTicker ticker = new ManualTicker();
    private final ManualClock clock = new ManualClock();
    private final HouseholdLocks locks = new HouseholdLocks();

    @BeforeEach
    void coupleTheTicker() {
        clock.coupleTicker(ticker);
    }

    private void stepWallClock(Duration by) {
        clock.jumpTo(clock.instant().plus(by));
    }

    /** What a wait for the lock does when it is free, and what the wait of a taker is, for each kind. */
    private void take(Kind kind, Deadline deadline) throws Exception {
        switch (kind) {
            case COORDINATOR -> locks.underCoordinator(P1, deadline, () -> null);
            case VOLUME -> locks.underVolume(P1, deadline, () -> null);
            case TOPOLOGY_READ -> locks.underTopologyRead(deadline, () -> null);
            case TOPOLOGY_WRITE -> locks.underTopologyWrite(deadline, () -> null);
            case WRITE_THEN_READ -> locks.writeThenRead(deadline, () -> P1, () -> null);
            default -> throw new AssertionError(kind);
        }
    }

    /** The other thread's hold that makes {@code kind} wait: a coordinator's own lock, or the opposite T mode. */
    private void hold(Kind kind, HouseholdLocks.Body<Void> body) throws Exception {
        Deadline far = Deadline.after(ticker, Duration.ofHours(10));
        switch (kind) {
            case COORDINATOR -> locks.underCoordinator(P1, far, body);
            case VOLUME -> locks.underVolume(P1, far, body);
            case TOPOLOGY_READ -> locks.underTopologyWrite(far, body);
            case TOPOLOGY_WRITE, WRITE_THEN_READ -> locks.underTopologyRead(far, body);
            default -> throw new AssertionError(kind);
        }
    }

    /** Holds the lock on a virtual thread until released; the wait of {@code kind} can then only queue. */
    private final class Holder implements AutoCloseable {

        private final CountDownLatch held = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final CompletableFuture<Void> done = new CompletableFuture<>();

        Holder(Kind kind) throws InterruptedException {
            Thread.ofVirtual().start(() -> {
                try {
                    hold(kind, () -> {
                        held.countDown();
                        release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                        return null;
                    });
                    done.complete(null);
                } catch (Exception | AssertionError e) {
                    done.completeExceptionally(e);
                }
            });
            assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        }

        void release() {
            release.countDown();
        }

        @Override
        public void close() throws Exception {
            release.countDown();
            done.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        }
    }

    private CompletableFuture<Void> takeOnAnotherThread(Kind kind, Deadline deadline) {
        CompletableFuture<Void> result = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                take(kind, deadline);
                result.complete(null);
            } catch (Exception | AssertionError e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    private static int queued(HouseholdLocks locks, Kind kind) {
        return switch (kind) {
            case COORDINATOR -> locks.probe().coordinatorQueueLength(P1);
            case VOLUME -> locks.probe().volumeQueueLength(P1);
            case TOPOLOGY_READ, TOPOLOGY_WRITE, WRITE_THEN_READ -> locks.probe().topologyQueueLength();
            default -> throw new AssertionError(kind);
        };
    }

    private static void assertLockWaitFailure(CompletableFuture<Void> future) {
        assertThatThrownBy(() -> future.get(TestPatience.SECONDS, TimeUnit.SECONDS))
            .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(HouseholdLocks.LockWaitException.class);
    }

    private static Stream<Arguments> everyKindAndStep() {
        return Stream.of(Kind.values()).flatMap(kind -> Stream.of(HOUR, HOUR.negated())
            .map(step -> Arguments.of(kind, step)));
    }

    @ParameterizedTest
    @MethodSource("everyKindAndStep")
    void aLongWaitIsNotCutShortByAStepOfTheWallClock(Kind kind, Duration step) throws Exception {
        try (Holder holder = new Holder(kind)) {
            Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(60));
            stepWallClock(step);

            CompletableFuture<Void> waiter = takeOnAnotherThread(kind, deadline);
            Eventually.await("the waiter to queue for the lock", () -> queued(locks, kind) == 1);
            assertThat(waiter).isNotDone();
            holder.release();

            waiter.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        }
    }

    @ParameterizedTest
    @MethodSource("everyKindAndStep")
    void aShortWaitEndsWhenItsTimeIsUpWhateverTheWallClockDid(Kind kind, Duration step) throws Exception {
        try (Holder holder = new Holder(kind)) {
            Deadline deadline = Deadline.after(ticker, Duration.ofMillis(100));
            stepWallClock(step);

            assertLockWaitFailure(takeOnAnotherThread(kind, deadline));
        }
    }

    @ParameterizedTest
    @MethodSource("everyKindAndStep")
    void oneNanosecondBeforeTheDeadlineAFreeLockIsTakenAndAHeldOneIsWaitedForExactlyThatLong(Kind kind,
                                                                                            Duration step)
        throws Exception {
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));
        clock.advance(Duration.ofSeconds(5).minusNanos(1));
        stepWallClock(step);
        assertThat(deadline.remainingNanos()).isEqualTo(1L);

        take(kind, deadline);
        assertThat(locks.holdsNothing()).isTrue();
        List<Long> waits = new CopyOnWriteArrayList<>();
        try (Holder holder = new Holder(kind)) {
            locks.onWait(waits::add);
            assertThatThrownBy(() -> take(kind, deadline)).isInstanceOf(HouseholdLocks.LockWaitException.class);
        }
        assertThat(waits).as("the one timed wait was for the 1 ns that was left").containsExactly(1L);
        assertThat(locks.holdsNothing()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("everyKindAndStep")
    void atTheDeadlineAFreeLockIsStillTakenOnceAndAHeldOneIsNotWaitedFor(Kind kind, Duration step)
        throws Exception {
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));
        clock.advance(Duration.ofSeconds(5));
        stepWallClock(step);
        assertThat(deadline.remainingNanos()).isZero();

        take(kind, deadline);
        assertThat(locks.holdsNothing()).isTrue();
        List<Long> waits = new CopyOnWriteArrayList<>();
        try (Holder holder = new Holder(kind)) {
            locks.onWait(waits::add);
            assertThatThrownBy(() -> take(kind, deadline)).isInstanceOf(HouseholdLocks.LockWaitException.class);
        }
        assertThat(waits).as("the one timed wait was for 0 ns: it did not wait").containsExactly(0L);
        assertThat(locks.holdsNothing()).isTrue();
    }

    @ParameterizedTest
    @MethodSource("everyKindAndStep")
    void aDeadlineThatHasPassedForAnHourStillTriesOnceAndASteppedClockDoesNotRevive(Kind kind, Duration step)
        throws Exception {
        Deadline deadline = Deadline.after(ticker, Duration.ofSeconds(5));
        clock.advance(HOUR);
        stepWallClock(step);

        take(kind, deadline);
        try (Holder holder = new Holder(kind)) {
            assertThatThrownBy(() -> take(kind, deadline)).isInstanceOf(HouseholdLocks.LockWaitException.class);
        }
    }
}
