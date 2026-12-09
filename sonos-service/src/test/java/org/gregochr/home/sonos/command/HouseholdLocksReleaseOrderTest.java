package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/**
 * {@code writeThenRead} lets go of C before it lets go of T read, so that whoever can take T write finds every C and
 * V free. The seam stands where a thread descheduled between the two releases would, and a second thread tries then.
 */
class HouseholdLocksReleaseOrderTest {

    private static final PlayerId P1 = FakeIds.player(1);

    private final ManualClock clock = new ManualClock();
    private final HouseholdLocks locks = new HouseholdLocks();
    private final Deadline far = Deadline.after(clock.ticker(), Duration.ofSeconds(60));
    private final Deadline now = Deadline.after(clock.ticker(), Duration.ZERO);

    /** What a second thread finds: it takes T write if it can, and runs a coordinator sequence under it. */
    private Throwable secondThreadUnderTWrite() throws Exception {
        CompletableFuture<Throwable> outcome = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                locks.underTopologyWrite(now, () -> locks.underCoordinator(P1, now, () -> "ok"));
                outcome.complete(null);
            } catch (Exception | AssertionError e) {
                outcome.complete(e);
            }
        });
        return outcome.get(TestPatience.SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void aWriterThatGetsInBetweenTheTwoReleasesNeverFindsTheCoordinatorHeld() throws Exception {
        AtomicReference<Throwable> seen = new AtomicReference<>();
        locks.betweenReleases(() -> {
            try {
                seen.set(secondThreadUnderTWrite());
            } catch (Exception e) {
                seen.set(e);
            }
        });

        locks.writeThenRead(far, () -> P1, () -> "done");

        assertThat(seen.get()).isNotInstanceOf(IllegalStateException.class)
            .isInstanceOf(HouseholdLocks.LockWaitException.class);
    }

    @Test
    void onceItHasReturnedAWriterTakesTAndTheCoordinator() throws Exception {
        assertThat(locks.writeThenRead(far, () -> P1, () -> "done")).isEqualTo("done");

        assertThat(secondThreadUnderTWrite()).isNull();
    }

    @Test
    void whenTheReadPartThrowsBothTAndTheCoordinatorAreFreeForAnotherThread() throws Exception {
        assertThatThrownBy(() -> locks.writeThenRead(far, () -> P1, () -> {
            throw new IllegalArgumentException("boom");
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(locks.holdsNothing()).isTrue();
        assertThat(locks.holdsCoordinator(P1)).isFalse();
        assertThat(secondThreadUnderTWrite()).isNull();
    }

    @Test
    void whenTheSeamThrowsTReadIsStillReleased() throws Exception {
        locks.betweenReleases(() -> {
            throw new IllegalArgumentException("boom");
        });

        assertThatThrownBy(() -> locks.writeThenRead(far, () -> P1, () -> "done"))
            .isInstanceOf(IllegalArgumentException.class);

        locks.betweenReleases(() -> { });
        assertThat(locks.holdsNothing()).isTrue();
        assertThat(secondThreadUnderTWrite()).isNull();
    }
}
