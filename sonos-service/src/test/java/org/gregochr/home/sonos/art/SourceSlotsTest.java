package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.ArtSourceKey;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** One fetch per source at a time, and a map that cannot grow with the names a hostile favourite picks. */
class SourceSlotsTest {

    private static final ArtSourceKey ART = new ArtSourceKey.Host(new OutsideHost("art.example.com"));
    private static final ArtSourceKey OTHER = new ArtSourceKey.Host(new OutsideHost("other.example.com"));
    private static final ArtSourceKey PLAYER = new ArtSourceKey.Player(FakeIds.player(1));

    @Test
    void aSourceHasOnePermitAndAnotherSourceIsNotAffected() {
        SourceSlots slots = new SourceSlots(1);

        assertThat(slots.tryAcquire(ART)).isTrue();
        assertThat(slots.tryAcquire(ART)).isFalse();
        assertThat(slots.tryAcquire(OTHER)).isTrue();
        assertThat(slots.tryAcquire(PLAYER)).isTrue();
    }

    @Test
    void aReleasedPermitCanBeTakenAgain() {
        SourceSlots slots = new SourceSlots(1);
        slots.tryAcquire(ART);

        slots.release(ART);

        assertThat(slots.tryAcquire(ART)).isTrue();
    }

    @Test
    void theMapDropsAnEntryWhenItsLastPermitReturns() {
        SourceSlots slots = new SourceSlots(2);
        slots.tryAcquire(ART);
        slots.tryAcquire(ART);
        slots.tryAcquire(OTHER);
        assertThat(slots.sources()).isEqualTo(2);

        slots.release(ART);
        assertThat(slots.sources()).isEqualTo(2);
        slots.release(ART);
        slots.release(OTHER);

        assertThat(slots.sources()).isZero();
    }

    @Test
    void severalPermitsAreCountedPerSource() {
        SourceSlots slots = new SourceSlots(2);

        assertThat(slots.tryAcquire(ART)).isTrue();
        assertThat(slots.tryAcquire(ART)).isTrue();
        assertThat(slots.tryAcquire(ART)).isFalse();
    }

    @Test
    void releasingWhatWasNeverTakenIsAnError() {
        SourceSlots slots = new SourceSlots(1);

        assertThatThrownBy(() -> slots.release(ART)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aWaitingAcquireTakesAFreePermitAtOnce() throws InterruptedException {
        SourceSlots slots = new SourceSlots(1);

        assertThat(slots.tryAcquire(ART, TimeUnit.SECONDS.toNanos(1))).isTrue();
        assertThat(slots.sources()).isEqualTo(1);
    }

    @Test
    void aWaitingAcquireWithNoTimeLeftDoesNotWait() throws InterruptedException {
        SourceSlots slots = new SourceSlots(1);
        slots.tryAcquire(ART);

        assertThat(slots.tryAcquire(ART, 0)).isFalse();
        assertThat(slots.tryAcquire(ART, -5)).isFalse();
    }

    @Test
    void aWaitingAcquireGivesUpWhenItsTimeHasPassed() throws InterruptedException {
        SourceSlots slots = new SourceSlots(1);
        slots.tryAcquire(ART);
        long before = System.nanoTime();

        assertThat(slots.tryAcquire(ART, TimeUnit.MILLISECONDS.toNanos(20))).isFalse();

        assertThat(System.nanoTime() - before).isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(20));
    }

    @Test
    void aWaitingAcquireTakesThePermitAReleaseGivesBack() throws Exception {
        SourceSlots slots = new SourceSlots(1);
        slots.tryAcquire(ART);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            AtomicReference<Thread> waiting = new AtomicReference<>();
            Future<Boolean> waiter = pool.submit(() -> {
                waiting.set(Thread.currentThread());
                return slots.tryAcquire(ART, TimeUnit.SECONDS.toNanos(TestPatience.SECONDS));
            });
            Eventually.await("the acquire is waiting for a permit", () -> waiting.get() != null
                && waiting.get().getState() == Thread.State.TIMED_WAITING);
            slots.release(ART);

            assertThat(waiter.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
            assertThat(slots.sources()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aWaitingAcquireThatIsInterruptedSaysSo() {
        SourceSlots slots = new SourceSlots(1);
        slots.tryAcquire(ART);
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> slots.tryAcquire(ART, TimeUnit.SECONDS.toNanos(1)))
                .isInstanceOf(InterruptedException.class);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void theSlotsRefuseWhatCannotWork() {
        SourceSlots slots = new SourceSlots(1);

        assertThatThrownBy(() -> new SourceSlots(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> slots.tryAcquire(null)).isInstanceOf(NullPointerException.class);
    }
}
