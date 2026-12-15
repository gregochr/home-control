package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.LinkThreads;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/**
 * W(p), the per-player volume-write lock (finding B8): taken only under T, never twice, never above V or C's level,
 * never on a link thread, and free by construction under T write.
 */
class HouseholdLocksVolumeWriteTest {

    private static final PlayerId P1 = FakeIds.player(1);
    private static final PlayerId P2 = FakeIds.player(2);

    private final ManualClock clock = new ManualClock();
    private final HouseholdLocks locks = new HouseholdLocks();
    private final Deadline far = Deadline.after(clock.ticker(), Duration.ofSeconds(60));
    private final Deadline now = Deadline.after(clock.ticker(), Duration.ZERO);

    private static Void nothing() {
        return null;
    }

    /** Holds T for reading and W of a player on another thread until the latch is released. */
    private Thread holderOf(PlayerId player, CountDownLatch release) throws InterruptedException {
        CountDownLatch held = new CountDownLatch(1);
        Thread thread = Thread.ofVirtual().start(() -> {
            try {
                locks.underTopologyRead(far, () -> locks.underVolumeWrite(player, far, () -> {
                    held.countDown();
                    release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                    return nothing();
                }));
            } catch (HouseholdLocks.LockWaitException | InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        return thread;
    }

    @Test
    void wWithoutTIsRefused() {
        assertThatThrownBy(() -> locks.underVolumeWrite(P1, far, HouseholdLocksVolumeWriteTest::nothing))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("only while holding T");

        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void wWithoutTIsRefusedEvenUnderACoordinatorOrVolumeLock() throws Exception {
        locks.underCoordinator(P1, far, () -> {
            assertThatThrownBy(() -> locks.underVolumeWrite(P1, far, HouseholdLocksVolumeWriteTest::nothing))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("only while holding T");
            return nothing();
        });
        locks.underVolume(P1, far, () -> {
            assertThatThrownBy(() -> locks.underVolumeWrite(P1, far, HouseholdLocksVolumeWriteTest::nothing))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("only while holding T");
            return nothing();
        });
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void twoWsAreNeverHeldTogetherNotEvenTheSamePlayers() throws Exception {
        locks.underTopologyRead(far, () -> locks.underVolumeWrite(P1, far, () -> {
            assertThatThrownBy(() -> locks.underVolumeWrite(P2, far, HouseholdLocksVolumeWriteTest::nothing))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("another W");
            assertThatThrownBy(() -> locks.underVolumeWrite(P1, far, HouseholdLocksVolumeWriteTest::nothing))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("another W");
            return nothing();
        }));

        assertThat(locks.holdsNothing()).isTrue();
        locks.underTopologyRead(far, () -> locks.underVolumeWrite(P2, far, HouseholdLocksVolumeWriteTest::nothing));
    }

    @Test
    void wMayBeTakenUnderTForReadingAndUnderCOrV() throws Exception {
        locks.underTopologyRead(far, () -> locks.underVolumeWrite(P1, far, HouseholdLocksVolumeWriteTest::nothing));
        locks.underTopologyRead(far, () -> locks.underCoordinator(P1, far,
            () -> locks.underVolumeWrite(P2, far, HouseholdLocksVolumeWriteTest::nothing)));
        locks.underTopologyRead(far, () -> locks.underVolume(P1, far,
            () -> locks.underVolumeWrite(P2, far, HouseholdLocksVolumeWriteTest::nothing)));

        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aCoordinatorOrVolumeLockOrTWhileHoldingWIsRefused() throws Exception {
        locks.underTopologyRead(far, () -> locks.underVolumeWrite(P1, far, () -> {
            assertThatThrownBy(() -> locks.underVolume(P2, far, HouseholdLocksVolumeWriteTest::nothing))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("volume-write");
            assertThatThrownBy(() -> locks.underCoordinator(P2, far, HouseholdLocksVolumeWriteTest::nothing))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("volume-write");
            assertThatThrownBy(() -> locks.underTopologyRead(far, HouseholdLocksVolumeWriteTest::nothing))
                .isInstanceOf(IllegalStateException.class);
            return nothing();
        }));

        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void wWhileHoldingTheStateLockIsRefusedAndTheStateLockIsAllowedUnderW() throws Exception {
        AtomicReference<Throwable> refused = new AtomicReference<>();
        locks.underTopologyRead(far, () -> {
            locks.stateLock().run(() -> {
                try {
                    locks.underVolumeWrite(P1, far, HouseholdLocksVolumeWriteTest::nothing);
                } catch (IllegalStateException e) {
                    refused.set(e);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            return nothing();
        });
        assertThat(refused.get()).hasMessageContaining("state lock");

        AtomicReference<Boolean> ran = new AtomicReference<>(false);
        locks.underTopologyRead(far, () -> locks.underVolumeWrite(P1, far, () -> {
            locks.stateLock().run(() -> ran.set(true));
            return nothing();
        }));
        assertThat(ran.get()).isTrue();
        assertThat(locks.holdsNothing()).isTrue();
    }

    @Test
    void aLinkThreadMayNotTakeW() throws Exception {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread link = LinkThreads.marking(Thread.ofVirtual().factory()).newThread(() -> {
            try {
                locks.underVolumeWrite(P1, far, HouseholdLocksVolumeWriteTest::nothing);
            } catch (IllegalStateException e) {
                thrown.set(e);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        link.start();
        Bounded.join(link);

        assertThat(thrown.get()).hasMessageContaining("link thread");
    }

    @Test
    void aWaitForWThatRunsOutIsALockWaitAndLeavesTheTHoldOnly() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holderOf(P1, release);

        locks.underTopologyRead(far, () -> {
            assertThatThrownBy(() -> locks.underVolumeWrite(P1, now, HouseholdLocksVolumeWriteTest::nothing))
                .isInstanceOf(HouseholdLocks.LockWaitException.class).hasMessageContaining("volume-write");
            assertThat(locks.holdsNothing()).isFalse();
            // Another player's W is a different lock.
            return locks.underVolumeWrite(P2, now, HouseholdLocksVolumeWriteTest::nothing);
        });

        assertThat(locks.holdsNothing()).isTrue();
        release.countDown();
        Bounded.join(holder);
    }

    @Test
    void aWaiterForWIsQueuedFairlyCountedPerPlayerAndGetsItWhenItIsReleased() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = holderOf(P1, release);
        AtomicReference<Boolean> got = new AtomicReference<>(false);
        Thread waiter = Thread.ofVirtual().start(() -> {
            try {
                locks.underTopologyRead(far, () -> locks.underVolumeWrite(P1, far, () -> {
                    got.set(true);
                    return nothing();
                }));
            } catch (HouseholdLocks.LockWaitException | InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        Eventually.await("a waiter for W", () -> locks.probe().volumeWriteQueueLength(P1) == 1);

        assertThat(locks.probe().volumeWriteQueueLength(P2)).isZero();
        assertThat(got.get()).isFalse();
        release.countDown();
        Bounded.join(waiter);
        Bounded.join(holder);

        assertThat(got.get()).isTrue();
        assertThat(locks.probe().volumeWriteQueueLength(P1)).isZero();
    }

    @Test
    void wIsFreeByConstructionUnderTWriteSoItIsNeverWaitedForThere() throws Exception {
        List<Long> waits = new ArrayList<>();
        locks.onWait(waits::add);

        locks.underTopologyWrite(now, () -> {
            waits.clear();
            return locks.underVolumeWrite(P1, now, () -> {
                assertThat(locks.holdsNothing()).isFalse();
                return nothing();
            });
        });
        assertThat(waits).as("no timed wait for a lock that is free under T write").isEmpty();
        assertThat(locks.holdsNothing()).isTrue();

        locks.underTopologyRead(far, () -> locks.underVolumeWrite(P1, far, HouseholdLocksVolumeWriteTest::nothing));
        assertThat(waits).as("under T read the wait is timed").hasSize(2);
    }

    @Test
    void wIsReleasedWhenItsBodyThrows() throws Exception {
        assertThatThrownBy(() -> locks.underTopologyRead(far, () -> locks.underVolumeWrite(P1, far, () -> {
            throw new IllegalArgumentException("boom");
        }))).isInstanceOf(IllegalArgumentException.class);

        assertThat(locks.holdsNothing()).isTrue();
        locks.underTopologyRead(now, () -> locks.underVolumeWrite(P1, now, HouseholdLocksVolumeWriteTest::nothing));
    }
}
