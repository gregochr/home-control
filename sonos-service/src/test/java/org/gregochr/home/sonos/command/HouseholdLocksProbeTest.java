package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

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
}
