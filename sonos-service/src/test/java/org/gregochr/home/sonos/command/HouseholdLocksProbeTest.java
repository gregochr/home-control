package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** The probe reports who is parked at which lock, and nobody for a lock nobody waits for. */
class HouseholdLocksProbeTest {

    private static final PlayerId P1 = FakeIds.player(1);

    private final ManualClock clock = new ManualClock();
    private final HouseholdLocks locks = new HouseholdLocks();
    private final Deadline far = Deadline.after(clock.ticker(), Duration.ofSeconds(60));

    @Test
    void aThreadParkedAtTIsSeenAndAThreadThatIsNotIsNot() throws Exception {
        Thread bystander = new Thread(() -> { });
        locks.underTopologyRead(far, () -> {
            Thread writer = Thread.ofVirtual().start(() -> {
                try {
                    locks.underTopologyWrite(far, () -> null);
                } catch (HouseholdLocks.LockWaitException | InterruptedException e) {
                    throw new AssertionError(e);
                }
            });
            assertThat(locks.probe().topologyHasQueuedThread(bystander)).isFalse();
            Eventually.await("the writer to park at T", () -> locks.probe().topologyHasQueuedThread(writer));
            assertThat(locks.probe().topologyQueueLength()).isEqualTo(1);
            assertThat(locks.probe().topologyHasQueuedThread(bystander)).isFalse();
            return null;
        });
    }

    @Test
    void aPlayerWithNoLockYetHasNoQueue() {
        assertThat(locks.probe().coordinatorQueueLength(P1)).isZero();
        assertThat(locks.probe().volumeQueueLength(P1)).isZero();
        assertThat(locks.probe().volumeWriteQueueLength(P1)).isZero();
        assertThat(locks.probe().coordinatorHasQueuedThread(P1, Thread.currentThread())).isFalse();
        assertThat(locks.probe().volumeHasQueuedThread(P1, Thread.currentThread())).isFalse();
    }

    @Test
    void aLockWithNothingQueuedHasNoQueueAndSeesNoThread() {
        ReentrantLock coordinator = new ReentrantLock();
        ReentrantLock volume = new ReentrantLock();
        ReentrantLock volumeWrite = new ReentrantLock();
        HouseholdLocksProbe probe = probeOf(coordinator, volume, volumeWrite);

        assertThat(probe.coordinatorHasQueuedThread(P1, Thread.currentThread())).isFalse();
        assertThat(probe.coordinatorQueueLength(P1)).isZero();
        assertThat(probe.volumeHasQueuedThread(P1, Thread.currentThread())).isFalse();
        assertThat(probe.volumeQueueLength(P1)).isZero();
        assertThat(probe.volumeWriteQueueLength(P1)).isZero();
    }

    @Test
    void aThreadParkedAtAHeldCoordinatorLockIsSeen() throws Exception {
        ReentrantLock coordinator = new ReentrantLock();
        HouseholdLocksProbe probe = probeOf(coordinator, new ReentrantLock(), new ReentrantLock());
        coordinator.lock();
        try {
            Thread waiter = parkAt(coordinator);
            Eventually.await("the waiter to park at the coordinator lock",
                    () -> probe.coordinatorHasQueuedThread(P1, waiter));
            assertThat(probe.coordinatorQueueLength(P1)).isGreaterThanOrEqualTo(1);
            assertThat(probe.coordinatorHasQueuedThread(P1, Thread.currentThread())).isFalse();
        } finally {
            coordinator.unlock();
        }
    }

    @Test
    void aThreadParkedAtAHeldVolumeLockIsSeen() throws Exception {
        ReentrantLock volume = new ReentrantLock();
        HouseholdLocksProbe probe = probeOf(new ReentrantLock(), volume, new ReentrantLock());
        volume.lock();
        try {
            Thread waiter = parkAt(volume);
            Eventually.await("the waiter to park at the volume lock", () -> probe.volumeHasQueuedThread(P1, waiter));
            assertThat(probe.volumeQueueLength(P1)).isGreaterThanOrEqualTo(1);
            assertThat(probe.volumeHasQueuedThread(P1, Thread.currentThread())).isFalse();
        } finally {
            volume.unlock();
        }
    }

    @Test
    void aThreadParkedAtAHeldVolumeWriteLockCountsInItsQueue() throws Exception {
        ReentrantLock volumeWrite = new ReentrantLock();
        HouseholdLocksProbe probe = probeOf(new ReentrantLock(), new ReentrantLock(), volumeWrite);
        volumeWrite.lock();
        try {
            parkAt(volumeWrite);
            Eventually.await("the waiter to park at the volume-write lock",
                    () -> probe.volumeWriteQueueLength(P1) >= 1);
            assertThat(probe.volumeWriteQueueLength(P1)).isGreaterThanOrEqualTo(1);
        } finally {
            volumeWrite.unlock();
        }
    }

    private static Thread parkAt(ReentrantLock lock) {
        return Thread.ofVirtual().start(() -> {
            lock.lock();
            lock.unlock();
        });
    }

    private static HouseholdLocksProbe probeOf(ReentrantLock coordinator, ReentrantLock volume,
                                               ReentrantLock volumeWrite) {
        return new HouseholdLocksProbe(new ReentrantReadWriteLock(), Map.of(P1, coordinator), Map.of(P1, volume),
                Map.of(P1, volumeWrite));
    }
}
