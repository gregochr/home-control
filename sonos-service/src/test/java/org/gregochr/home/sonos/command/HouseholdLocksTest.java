package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.LinkThreads;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** The lock rules: each violation throws, the waits are timed and fair, and nothing is left held. */
class HouseholdLocksTest {

    private static final PlayerId P1 = FakeIds.player(1);
    private static final PlayerId P2 = FakeIds.player(2);

    private final ManualClock clock = new ManualClock();
    private final HouseholdLocks locks = new HouseholdLocks();
    private final Deadline far = Deadline.after(clock.ticker(), Duration.ofSeconds(60));
    private final Deadline now = Deadline.after(clock.ticker(), Duration.ZERO);

    /** Runs a task on a virtual thread and gives its failure, if any, back as the future's. */
    private static final class Worker {

        private final CompletableFuture<Void> done = new CompletableFuture<>();
        private final Thread thread;

        Worker(Task task) {
            this.thread = Thread.ofVirtual().unstarted(() -> {
                try {
                    task.run();
                    done.complete(null);
                } catch (Exception | AssertionError e) {
                    done.completeExceptionally(e);
                }
            });
        }

        Worker start() {
            thread.start();
            return this;
        }

        void join() throws InterruptedException {
            failure();
        }

        Throwable failure() throws InterruptedException {
            try {
                done.get(TestPatience.SECONDS, TimeUnit.SECONDS);
                return null;
            } catch (ExecutionException e) {
                return e.getCause();
            } catch (TimeoutException e) {
                throw new AssertionError("The worker did not finish", e);
            }
        }
    }

    /** A task that may throw what the locks throw. */
    @FunctionalInterface
    private interface Task {

        void run() throws Exception;
    }

    /** Takes a lock and runs a body under it. */
    @FunctionalInterface
    private interface Taker {

        void take(HouseholdLocks.Body<Void> body) throws Exception;
    }

    /** A body that does nothing. */
    private static Void nothing() {
        return null;
    }

    private Worker holding(CountDownLatch held, CountDownLatch release, Taker taker) {
        return new Worker(() -> taker.take(() -> {
            held.countDown();
            release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            return nothing();
        }));
    }

    /** Holds a lock on another thread until the returned latch is released; returns once it is held. */
    private CountDownLatch holder(Taker taker) throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        holding(held, release, taker).start();
        assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        return release;
    }

    @Test
    void tWhileHoldingAnyLockIsRefused() throws Exception {
        locks.underCoordinator(P1, far, () -> {
            assertThatThrownBy(() -> locks.underTopologyRead(far, HouseholdLocksTest::nothing))
                .isInstanceOf(IllegalStateException.class);
            return nothing();
        });
        locks.underVolume(P1, far, () -> {
            assertThatThrownBy(() -> locks.underTopologyWrite(far, HouseholdLocksTest::nothing))
                .isInstanceOf(IllegalStateException.class);
            return nothing();
        });
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void tWhileHoldingTIsRefused() throws Exception {
        locks.underTopologyRead(far, () -> {
            assertThatThrownBy(() -> locks.underTopologyRead(far, HouseholdLocksTest::nothing))
                .isInstanceOf(IllegalStateException.class);
            return nothing();
        });
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aReadHoldCannotBeUpgradedToWrite() throws Exception {
        locks.underTopologyRead(far, () -> {
            assertThatThrownBy(() -> locks.underTopologyWrite(far, HouseholdLocksTest::nothing))
                .hasMessageContaining("upgraded");
            assertThatThrownBy(() -> locks.writeThenRead(far, () -> P1, HouseholdLocksTest::nothing))
                .hasMessageContaining("upgraded");
            return nothing();
        });
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void tWhileHoldingTheStateLockIsRefused() {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        locks.stateLock().run(() -> {
            try {
                locks.underTopologyRead(far, HouseholdLocksTest::nothing);
            } catch (IllegalStateException e) {
                thrown.set(e);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });

        assertThat(thrown.get()).isInstanceOf(IllegalStateException.class);
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void twoLevelTwoLocksAreNeverHeldTogether() throws Exception {
        locks.underTopologyRead(far, () -> {
            locks.underCoordinator(P1, far, () -> {
                assertThatThrownBy(() -> locks.underVolume(P1, far, HouseholdLocksTest::nothing))
                    .isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> locks.underCoordinator(P2, far, HouseholdLocksTest::nothing))
                    .isInstanceOf(IllegalStateException.class);
                return nothing();
            });
            locks.underVolume(P1, far, () -> {
                assertThatThrownBy(() -> locks.underCoordinator(P1, far, HouseholdLocksTest::nothing))
                    .isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> locks.underVolume(P2, far, HouseholdLocksTest::nothing))
                    .isInstanceOf(IllegalStateException.class);
                return nothing();
            });
            return nothing();
        });
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aLevelTwoLockWhileHoldingTheStateLockIsRefused() {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        locks.stateLock().run(() -> {
            try {
                locks.underCoordinator(P1, far, HouseholdLocksTest::nothing);
            } catch (IllegalStateException e) {
                thrown.set(e);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });

        assertThat(thrown.get()).hasMessageContaining("state lock");
    }

    @Test
    void theStateLockIsNotReentrantAndIsAllowedUnderTAndC() throws Exception {
        AtomicBoolean ran = new AtomicBoolean();
        locks.underTopologyRead(far, () -> locks.underCoordinator(P1, far, () -> {
            locks.stateLock().run(() -> ran.set(true));
            return nothing();
        }));
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        locks.stateLock().run(() -> {
            try {
                locks.stateLock().run(() -> { });
            } catch (IllegalStateException e) {
                thrown.set(e);
            }
        });

        assertThat(ran).isTrue();
        assertThat(thrown.get()).hasMessageContaining("reentrant");
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aLinkThreadMayNotTakeTCOrVButMayTakeTheStateLock() throws Exception {
        AtomicReference<Throwable> t = new AtomicReference<>();
        AtomicReference<Throwable> c = new AtomicReference<>();
        AtomicReference<Throwable> v = new AtomicReference<>();
        AtomicReference<Throwable> w = new AtomicReference<>();
        AtomicBoolean state = new AtomicBoolean();
        Thread link = LinkThreads.marking(Thread.ofVirtual().factory()).newThread(() -> {
            t.set(failure(() -> locks.underTopologyRead(far, HouseholdLocksTest::nothing)));
            c.set(failure(() -> locks.underCoordinator(P1, far, HouseholdLocksTest::nothing)));
            v.set(failure(() -> locks.underVolume(P1, far, HouseholdLocksTest::nothing)));
            w.set(failure(() -> locks.writeThenRead(far, () -> P1, HouseholdLocksTest::nothing)));
            locks.stateLock().run(() -> state.set(true));
        });
        link.start();
        Bounded.join(link);

        assertThat(t.get()).hasMessageContaining("link thread");
        assertThat(c.get()).hasMessageContaining("link thread");
        assertThat(v.get()).hasMessageContaining("link thread");
        assertThat(w.get()).hasMessageContaining("link thread");
        assertThat(state).isTrue();
    }

    private static Throwable failure(Task task) {
        try {
            task.run();
            return null;
        } catch (IllegalStateException e) {
            return e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void writeThenReadLetsReadersInButNotWritersOnceItHasDowngraded() throws Exception {
        locks.writeThenRead(far, () -> P1, () -> {
            Worker reader = new Worker(() -> locks.underTopologyRead(now, HouseholdLocksTest::nothing)).start();
            reader.join();
            Worker writer = new Worker(() -> locks.underTopologyWrite(now, HouseholdLocksTest::nothing)).start();
            assertThat(writer.failure()).isInstanceOf(HouseholdLocks.LockWaitException.class);
            return nothing();
        });

        assertThat(locks.holdsNothing()).isTrue();
        locks.underTopologyWrite(now, HouseholdLocksTest::nothing);
    }

    @Test
    void writeThenReadHoldsTheWriteLockForTheWritePartAndTheCoordinatorThroughTheReadPart() throws Exception {
        AtomicBoolean readersBlockedDuringTheWritePart = new AtomicBoolean();
        locks.writeThenRead(far, () -> {
            Worker reader = new Worker(() -> locks.underTopologyRead(now, HouseholdLocksTest::nothing)).start();
            readersBlockedDuringTheWritePart.set(reader.failure() instanceof HouseholdLocks.LockWaitException);
            return P1;
        }, () -> {
            Worker other = new Worker(() -> locks.underCoordinator(P1, now, HouseholdLocksTest::nothing)).start();
            assertThat(other.failure()).isInstanceOf(HouseholdLocks.LockWaitException.class);
            Worker elsewhere = new Worker(() -> locks.underCoordinator(P2, far, HouseholdLocksTest::nothing))
                .start();
            elsewhere.join();
            return nothing();
        });

        assertThat(readersBlockedDuringTheWritePart).isTrue();
        assertThat(locks.holdsNothing()).isTrue();
        locks.underCoordinator(P1, now, HouseholdLocksTest::nothing);
    }

    @Test
    void writeThenReadReturnsTheReadPartsResult() throws Exception {
        assertThat(locks.writeThenRead(far, () -> P1, () -> "done")).isEqualTo("done");
    }

    @Test
    void writeThenReadWhileHoldingAnyLockIsRefused() throws Exception {
        locks.underCoordinator(P1, far, () -> {
            assertThatThrownBy(() -> locks.writeThenRead(far, () -> P1, HouseholdLocksTest::nothing))
                .isInstanceOf(IllegalStateException.class);
            return nothing();
        });
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aWritePartThatThrowsReleasesTheWriteLockAndHoldsNothing() throws Exception {
        assertThatThrownBy(() -> locks.writeThenRead(far, () -> {
            throw new IllegalArgumentException("boom");
        }, HouseholdLocksTest::nothing)).isInstanceOf(IllegalArgumentException.class);

        assertThat(locks.holdsNothing()).isTrue();
        locks.underTopologyWrite(now, HouseholdLocksTest::nothing);
    }

    @Test
    void aReadPartThatThrowsReleasesTheReadHoldAndTheCoordinator() throws Exception {
        assertThatThrownBy(() -> locks.writeThenRead(far, () -> P1, () -> {
            throw new IllegalArgumentException("boom");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(locks.holdsNothing()).isTrue();
        locks.underTopologyWrite(now, () -> locks.underCoordinator(P1, now, HouseholdLocksTest::nothing));
    }

    @Test
    void writeThenReadWaitsForTAndGivesUpAtItsDeadline() throws Exception {
        CountDownLatch release = holder(body -> locks.underTopologyWrite(far, body));

        assertThatThrownBy(() -> locks.writeThenRead(now, () -> P1, HouseholdLocksTest::nothing))
            .isInstanceOf(HouseholdLocks.LockWaitException.class);

        assertThat(locks.holdsNothing()).isTrue();
        release.countDown();
    }

    @Test
    void aCoordinatorLockThatIsNotFreeUnderTheWriteInWriteThenReadIsABugAndReleasesEverything() throws Exception {
        CountDownLatch release = holder(body -> locks.underCoordinator(P1, far, body));

        assertThatThrownBy(() -> locks.writeThenRead(far, () -> P1, HouseholdLocksTest::nothing))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("not free under T write");

        assertThat(locks.holdsNothing()).isTrue();
        locks.underTopologyWrite(now, HouseholdLocksTest::nothing);
        release.countDown();
    }

    @Test
    void aPassedDeadlineStillTriesOnceAndSucceedsWhenTheLockIsFree() throws Exception {
        Deadline past = Deadline.after(clock.ticker(), Duration.ofSeconds(-10));
        AtomicBoolean ran = new AtomicBoolean();
        locks.underTopologyRead(past, () -> locks.underCoordinator(P1, past, () -> {
            ran.set(true);
            return nothing();
        }));
        locks.underTopologyWrite(past, () -> locks.underVolume(P1, past, () -> {
            ran.set(true);
            return nothing();
        }));

        assertThat(ran).isTrue();
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aWaitThatRunsOutIsALockWaitForEachLock() throws Exception {
        CountDownLatch release = holder(body -> locks.underTopologyWrite(far, body));
        assertThatThrownBy(() -> locks.underTopologyRead(now, HouseholdLocksTest::nothing))
            .isInstanceOf(HouseholdLocks.LockWaitException.class);
        assertThatThrownBy(() -> locks.underTopologyWrite(now, HouseholdLocksTest::nothing))
            .isInstanceOf(HouseholdLocks.LockWaitException.class);
        release.countDown();

        CountDownLatch releaseC = holder(body -> locks.underCoordinator(P1, far, body));
        assertThatThrownBy(() -> locks.underCoordinator(P1, now, HouseholdLocksTest::nothing))
            .isInstanceOf(HouseholdLocks.LockWaitException.class);
        assertThat(locks.holdsNothing()).isTrue();
        releaseC.countDown();

        CountDownLatch releaseV = holder(body -> locks.underVolume(P1, far, body));
        assertThatThrownBy(() -> locks.underVolume(P1, now, HouseholdLocksTest::nothing))
            .isInstanceOf(HouseholdLocks.LockWaitException.class);
        assertThat(locks.holdsNothing()).isTrue();
        releaseV.countDown();
    }

    @Test
    void aLevelTwoLockThatIsNotFreeUnderTWriteIsABugNotAWait() throws Exception {
        CountDownLatch release = holder(body -> locks.underCoordinator(P1, far, body));
        locks.underTopologyWrite(far, () -> {
            assertThatThrownBy(() -> locks.underCoordinator(P1, far, HouseholdLocksTest::nothing))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("not free under T write");
            return nothing();
        });
        release.countDown();
        assertThat(locks.holdsNothing()).isTrue();

        CountDownLatch releaseV = holder(body -> locks.underVolume(P1, far, body));
        locks.underTopologyWrite(far, () -> {
            assertThatThrownBy(() -> locks.underVolume(P1, far, HouseholdLocksTest::nothing))
                .isInstanceOf(IllegalStateException.class);
            return nothing();
        });
        releaseV.countDown();
    }

    @Test
    void aWaiterIsQueuedFairlyAndGetsTheLockWhenItIsReleased() throws Exception {
        AtomicBoolean got = new AtomicBoolean();
        Worker writer = new Worker(() -> locks.underTopologyWrite(far, () -> {
            got.set(true);
            return nothing();
        }));
        locks.underTopologyRead(far, () -> {
            writer.start();
            Eventually.await("the writer to queue for T", () -> locks.probe().topologyHasQueuedThread(writer.thread));
            assertThat(locks.probe().topologyQueueLength()).isEqualTo(1);
            assertThat(got).isFalse();
            return nothing();
        });
        writer.join();

        assertThat(got).isTrue();
        assertThat(locks.probe().topologyQueueLength()).isZero();
    }

    @Test
    void coordinatorAndVolumeWaitersAreCountedToo() throws Exception {
        CountDownLatch release = holder(body -> locks.underCoordinator(P1, far, body));
        Worker waiter = new Worker(() -> locks.underCoordinator(P1, far, HouseholdLocksTest::nothing)).start();
        Eventually.await("a waiter for C", () -> locks.probe().coordinatorHasQueuedThread(P1, waiter.thread));
        assertThat(locks.probe().coordinatorQueueLength(P1)).isEqualTo(1);
        assertThat(locks.probe().coordinatorQueueLength(P2)).isZero();
        assertThat(locks.probe().coordinatorHasQueuedThread(P2, waiter.thread)).isFalse();
        release.countDown();
        waiter.join();

        CountDownLatch releaseV = holder(body -> locks.underVolume(P1, far, body));
        Worker waiterV = new Worker(() -> locks.underVolume(P1, far, HouseholdLocksTest::nothing)).start();
        Eventually.await("a waiter for V", () -> locks.probe().volumeHasQueuedThread(P1, waiterV.thread));
        assertThat(locks.probe().volumeQueueLength(P1)).isEqualTo(1);
        assertThat(locks.probe().volumeQueueLength(P2)).isZero();
        assertThat(locks.probe().volumeHasQueuedThread(P2, waiterV.thread)).isFalse();
        releaseV.countDown();
        waiterV.join();
    }

    @Test
    void anInterruptedWaiterRethrowsAndHoldsNothing() throws Exception {
        AtomicBoolean empty = new AtomicBoolean();
        Worker writer = new Worker(() -> {
            try {
                locks.underTopologyWrite(far, HouseholdLocksTest::nothing);
            } catch (InterruptedException e) {
                empty.set(locks.holdsNothing());
                throw e;
            }
        });
        locks.underTopologyRead(far, () -> {
            writer.start();
            Eventually.await("the writer to queue for T", () -> locks.probe().topologyHasQueuedThread(writer.thread));

            writer.thread.interrupt();

            assertThat(writer.failure()).isInstanceOf(InterruptedException.class);
            return nothing();
        });

        assertThat(empty).isTrue();
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aFailedSecondLockLeavesTheFirstHeldAndNothingElse() throws Exception {
        CountDownLatch release = holder(body -> locks.underCoordinator(P1, far, body));

        locks.underTopologyRead(far, () -> {
            assertThatThrownBy(() -> locks.underCoordinator(P1, now, HouseholdLocksTest::nothing))
                .isInstanceOf(HouseholdLocks.LockWaitException.class);
            assertThat(locks.holdsNothing()).isFalse();
            return nothing();
        });

        assertThat(locks.holdsNothing()).isTrue();
        release.countDown();
    }

    @Test
    void aLockIsReleasedWhenItsBodyThrows() throws Exception {
        assertThatThrownBy(() -> locks.underTopologyRead(far, () -> {
            throw new IllegalArgumentException("boom");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(locks.holdsNothing()).isTrue();
        locks.underTopologyWrite(now, () -> locks.underVolume(P1, now, HouseholdLocksTest::nothing));
    }
}
