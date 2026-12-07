package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.LinkThreads;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** The lock rules: each violation throws, the waits are timed and fair, and nothing is left held. */
class HouseholdLocksTest {

    private static final PlayerId P1 = FakeIds.player(1);
    private static final PlayerId P2 = FakeIds.player(2);

    private final ManualClock clock = new ManualClock();
    private final HouseholdLocks locks = new HouseholdLocks(clock);
    private final Instant far = clock.instant().plusSeconds(60);
    private final Instant now = clock.instant();

    /** Runs a body on a virtual thread and gives its failure, if any, back as the future's. */
    private static final class Worker {

        private final CompletableFuture<Void> done = new CompletableFuture<>();
        private final Thread thread;

        Worker(Body body) {
            this.thread = Thread.ofVirtual().unstarted(() -> {
                try {
                    body.run();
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

        void join() throws Exception {
            done.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        }

        Throwable failure() throws Exception {
            try {
                done.get(TestPatience.SECONDS, TimeUnit.SECONDS);
                return null;
            } catch (ExecutionException e) {
                return e.getCause();
            }
        }
    }

    /** A body that may throw what the locks throw. */
    @FunctionalInterface
    private interface Body {

        void run() throws Exception;
    }

    /** Takes a lock. */
    @FunctionalInterface
    private interface Taker {

        HouseholdLocks.Hold take() throws Exception;
    }

    private Worker holding(CountDownLatch held, CountDownLatch release, Taker taker) {
        return new Worker(() -> {
            try (HouseholdLocks.Hold ignored = taker.take()) {
                held.countDown();
                release.await(TestPatience.SECONDS, TimeUnit.SECONDS);
            }
        });
    }

    @Test
    void tWhileHoldingAnyLockIsRefused() throws Exception {
        try (HouseholdLocks.Hold c = locks.coordinator(P1, far)) {
            assertThatThrownBy(() -> locks.readTopology(far)).isInstanceOf(IllegalStateException.class);
            assertThat(c).isNotNull();
        }
        try (HouseholdLocks.Hold v = locks.volume(P1, far)) {
            assertThatThrownBy(() -> locks.writeTopology(far)).isInstanceOf(IllegalStateException.class);
            assertThat(v).isNotNull();
        }
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void tWhileHoldingTIsRefused() throws Exception {
        try (HouseholdLocks.Hold t = locks.readTopology(far)) {
            assertThatThrownBy(() -> locks.readTopology(far)).isInstanceOf(IllegalStateException.class);
            assertThat(t).isNotNull();
        }
    }

    @Test
    void aReadHoldCannotBeUpgradedToWrite() throws Exception {
        try (HouseholdLocks.Hold t = locks.readTopology(far)) {
            assertThatThrownBy(() -> locks.writeTopology(far)).hasMessageContaining("upgraded");
            assertThat(t).isNotNull();
        }
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void tWhileHoldingTheStateLockIsRefused() {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        locks.stateLock().run(() -> {
            try {
                locks.readTopology(far);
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
        try (HouseholdLocks.Hold t = locks.readTopology(far)) {
            try (HouseholdLocks.Hold c = locks.coordinator(P1, far)) {
                assertThatThrownBy(() -> locks.volume(P1, far)).isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> locks.coordinator(P2, far)).isInstanceOf(IllegalStateException.class);
                assertThat(c).isNotNull();
            }
            try (HouseholdLocks.Hold v = locks.volume(P1, far)) {
                assertThatThrownBy(() -> locks.coordinator(P1, far)).isInstanceOf(IllegalStateException.class);
                assertThatThrownBy(() -> locks.volume(P2, far)).isInstanceOf(IllegalStateException.class);
                assertThat(v).isNotNull();
            }
            assertThat(t).isNotNull();
        }
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aLevelTwoLockWhileHoldingTheStateLockIsRefused() {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        locks.stateLock().run(() -> {
            try {
                locks.coordinator(P1, far);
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
        try (HouseholdLocks.Hold t = locks.readTopology(far); HouseholdLocks.Hold c = locks.coordinator(P1, far)) {
            locks.stateLock().run(() -> ran.set(true));
            assertThat(t).isNotNull();
            assertThat(c).isNotNull();
        }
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
        AtomicBoolean state = new AtomicBoolean();
        Thread link = LinkThreads.marking(Thread.ofVirtual().factory()).newThread(() -> {
            t.set(failure(() -> locks.readTopology(far)));
            c.set(failure(() -> locks.coordinator(P1, far)));
            v.set(failure(() -> locks.volume(P1, far)));
            locks.stateLock().run(() -> state.set(true));
        });
        link.start();
        link.join();

        assertThat(t.get()).hasMessageContaining("link thread");
        assertThat(c.get()).hasMessageContaining("link thread");
        assertThat(v.get()).hasMessageContaining("link thread");
        assertThat(state).isTrue();
    }

    private static Throwable failure(Body body) {
        try {
            body.run();
            return null;
        } catch (IllegalStateException e) {
            return e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void downgradeLetsReadersInButNotWriters() throws Exception {
        HouseholdLocks.Hold write = locks.writeTopology(far);
        HouseholdLocks.Hold read = locks.downgrade(write);

        Worker reader = new Worker(() -> {
            try (HouseholdLocks.Hold ignored = locks.readTopology(now)) {
                assertThat(ignored).isNotNull();
            }
        }).start();
        reader.join();
        Worker writer = new Worker(() -> locks.writeTopology(now)).start();
        assertThat(writer.failure()).isInstanceOf(HouseholdLocks.LockWaitException.class);

        read.close();
        assertThat(locks.holdsNothing()).isTrue();
        write.close();
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void downgradeKeepsACoordinatorLockTakenUnderTheWriteHold() throws Exception {
        HouseholdLocks.Hold write = locks.writeTopology(far);
        HouseholdLocks.Hold c = locks.coordinator(P1, now);
        HouseholdLocks.Hold read = locks.downgrade(write);

        Worker other = new Worker(() -> locks.coordinator(P1, now)).start();
        assertThat(other.failure()).isInstanceOf(HouseholdLocks.LockWaitException.class);
        c.close();
        read.close();

        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aDowngradeNeedsAWriteHold() throws Exception {
        try (HouseholdLocks.Hold read = locks.readTopology(far)) {
            assertThatThrownBy(() -> locks.downgrade(read)).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(() -> locks.downgrade(null)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aPassedDeadlineStillTriesOnceAndSucceedsWhenTheLockIsFree() throws Exception {
        Instant past = clock.instant().minusSeconds(10);
        try (HouseholdLocks.Hold t = locks.readTopology(past); HouseholdLocks.Hold c = locks.coordinator(P1, past)) {
            assertThat(t).isNotNull();
            assertThat(c).isNotNull();
        }
        try (HouseholdLocks.Hold t = locks.writeTopology(past); HouseholdLocks.Hold v = locks.volume(P1, past)) {
            assertThat(t).isNotNull();
            assertThat(v).isNotNull();
        }
    }

    @Test
    void aWaitThatRunsOutIsALockWaitForEachLock() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Worker holder = holding(held, release, () -> locks.writeTopology(far));
        holder.start();
        assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> locks.readTopology(now)).isInstanceOf(HouseholdLocks.LockWaitException.class);
        assertThatThrownBy(() -> locks.writeTopology(now)).isInstanceOf(HouseholdLocks.LockWaitException.class);
        release.countDown();
        holder.failure();

        CountDownLatch heldC = new CountDownLatch(1);
        CountDownLatch releaseC = new CountDownLatch(1);
        Worker holderC = holding(heldC, releaseC, () -> locks.coordinator(P1, far));
        holderC.start();
        assertThat(heldC.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> locks.coordinator(P1, now)).isInstanceOf(HouseholdLocks.LockWaitException.class);
        assertThat(locks.holdsNothing()).isTrue();
        releaseC.countDown();
        holderC.failure();

        CountDownLatch heldV = new CountDownLatch(1);
        CountDownLatch releaseV = new CountDownLatch(1);
        Worker holderV = holding(heldV, releaseV, () -> locks.volume(P1, far));
        holderV.start();
        assertThat(heldV.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThatThrownBy(() -> locks.volume(P1, now)).isInstanceOf(HouseholdLocks.LockWaitException.class);
        releaseV.countDown();
        holderV.failure();
    }

    @Test
    void aLevelTwoLockThatIsNotFreeUnderTWriteIsABugNotAWait() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Worker holderC = holding(held, release, () -> locks.coordinator(P1, far));
        holderC.start();
        assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        try (HouseholdLocks.Hold t = locks.writeTopology(far)) {
            assertThatThrownBy(() -> locks.coordinator(P1, far)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not free under T write");
            assertThat(t).isNotNull();
        }
        release.countDown();
        holderC.failure();
        assertThat(locks.holdsNothing()).isTrue();

        CountDownLatch heldV = new CountDownLatch(1);
        CountDownLatch releaseV = new CountDownLatch(1);
        Worker holderV = holding(heldV, releaseV, () -> locks.volume(P1, far));
        holderV.start();
        assertThat(heldV.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        try (HouseholdLocks.Hold t = locks.writeTopology(far)) {
            assertThatThrownBy(() -> locks.volume(P1, far)).isInstanceOf(IllegalStateException.class);
            assertThat(t).isNotNull();
        }
        releaseV.countDown();
        holderV.failure();
    }

    @Test
    void aWaiterIsQueuedFairlyAndGetsTheLockWhenItIsReleased() throws Exception {
        HouseholdLocks.Hold read = locks.readTopology(far);
        AtomicBoolean got = new AtomicBoolean();
        Worker writer = new Worker(() -> {
            try (HouseholdLocks.Hold ignored = locks.writeTopology(far)) {
                got.set(true);
            }
        });
        writer.start();
        Eventually.await("the writer to queue for T", () -> locks.topologyHasQueuedThread(writer.thread));
        assertThat(locks.topologyQueueLength()).isEqualTo(1);
        assertThat(got).isFalse();

        read.close();
        writer.join();

        assertThat(got).isTrue();
        assertThat(locks.topologyQueueLength()).isZero();
    }

    @Test
    void coordinatorAndVolumeWaitersAreCountedToo() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Worker holder = holding(held, release, () -> locks.coordinator(P1, far));
        holder.start();
        assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        Worker waiter = new Worker(() -> locks.coordinator(P1, far).close()).start();
        Eventually.await("a waiter for C", () -> locks.coordinatorHasQueuedThread(P1, waiter.thread));
        assertThat(locks.coordinatorQueueLength(P1)).isEqualTo(1);
        assertThat(locks.coordinatorQueueLength(P2)).isZero();
        assertThat(locks.coordinatorHasQueuedThread(P2, waiter.thread)).isFalse();
        release.countDown();
        waiter.join();
        holder.join();

        CountDownLatch heldV = new CountDownLatch(1);
        CountDownLatch releaseV = new CountDownLatch(1);
        Worker holderV = holding(heldV, releaseV, () -> locks.volume(P1, far));
        holderV.start();
        assertThat(heldV.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        Worker waiterV = new Worker(() -> locks.volume(P1, far).close()).start();
        Eventually.await("a waiter for V", () -> locks.volumeHasQueuedThread(P1, waiterV.thread));
        assertThat(locks.volumeQueueLength(P1)).isEqualTo(1);
        assertThat(locks.volumeQueueLength(P2)).isZero();
        assertThat(locks.volumeHasQueuedThread(P2, waiterV.thread)).isFalse();
        releaseV.countDown();
        waiterV.join();
        holderV.join();
    }

    @Test
    void anInterruptedWaiterRethrowsAndHoldsNothing() throws Exception {
        HouseholdLocks.Hold read = locks.readTopology(far);
        AtomicBoolean empty = new AtomicBoolean();
        Worker writer = new Worker(() -> {
            try {
                locks.writeTopology(far);
            } catch (InterruptedException e) {
                empty.set(locks.holdsNothing());
                throw e;
            }
        });
        writer.start();
        Eventually.await("the writer to queue for T", () -> locks.topologyHasQueuedThread(writer.thread));

        writer.thread.interrupt();

        assertThat(writer.failure()).isInstanceOf(InterruptedException.class);
        assertThat(empty).isTrue();
        read.close();
    }

    @Test
    void aFailedSecondLockLeavesTheFirstHeldAndNothingElse() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Worker holder = holding(held, release, () -> locks.coordinator(P1, far));
        holder.start();
        assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();

        HouseholdLocks.Hold read = locks.readTopology(far);
        assertThatThrownBy(() -> locks.coordinator(P1, now)).isInstanceOf(HouseholdLocks.LockWaitException.class);
        assertThat(locks.holdsNothing()).isFalse();
        assertThatCode(read::close).doesNotThrowAnyException();
        assertThat(locks.holdsNothing()).isTrue();

        release.countDown();
        holder.failure();
    }

    @Test
    void closingAHoldTwiceReleasesItOnce() throws Exception {
        HouseholdLocks.Hold read = locks.readTopology(far);

        read.close();
        read.close();

        assertThat(locks.holdsNothing()).isTrue();
        try (HouseholdLocks.Hold again = locks.writeTopology(far)) {
            assertThat(again).isNotNull();
        }
    }
}
