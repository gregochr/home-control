package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtSourceKey;
import org.gregochr.home.sonos.device.OutsideHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The global slot of a fetch: what happens to a request whose source is free but the service's four are not. */
class FetchSlotsTest {

    private static final ArtSourceKey ONE = new ArtSourceKey.Host(new OutsideHost("one.example.com"));
    private static final ArtSourceKey TWO = new ArtSourceKey.Host(new OutsideHost("two.example.com"));
    private static final ArtSourceKey THREE = new ArtSourceKey.Host(new OutsideHost("three.example.com"));

    private final OutsideFetchRig rig = new OutsideFetchRig();
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void stop() {
        release.countDown();
        rig.stop();
    }

    private FetchSlots oneGlobalSlot(int waiters) {
        return new FetchSlots(rig.limits(waiters, 1), rig.ticker, new WaiterBudget(waiters));
    }

    private Future<ArtAnswer> holdTheGlobalSlot(FetchSlots slots) throws InterruptedException {
        Future<ArtAnswer> held = rig.pool.submit(() -> slots.run(ONE, rig.deadline(), () -> {
            entered.countDown();
            try {
                release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new ArtAnswer.Image(ArtRig.PNG);
        }));
        assertThat(entered.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        return held;
    }

    @Test
    void aRequestWhoseWaitForTheGlobalSlotIsOverIsBusyAndGivesItsSourceSlotBack() throws Exception {
        FetchSlots slots = oneGlobalSlot(16);
        Future<ArtAnswer> held = holdTheGlobalSlot(slots);
        Deadline flight = Deadline.after(rig.ticker, Duration.ofSeconds(1));
        rig.ticker.advance(Duration.ofSeconds(2));

        assertThat(slots.run(TWO, flight, () -> new ArtAnswer.Image(ArtRig.PNG))).isEqualTo(ArtAnswer.BUSY);

        assertThat(slots.sourcesHeld()).as("only the holder's source is held").isEqualTo(1);
        release.countDown();
        assertThat(held.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(slots.sourcesHeld()).isZero();
    }

    @Test
    void aRequestPastTheWaiterCapForTheGlobalSlotIsBusyAtOnce() throws Exception {
        FetchSlots slots = oneGlobalSlot(1);
        Future<ArtAnswer> held = holdTheGlobalSlot(slots);
        Future<ArtAnswer> waiting = rig.pool.submit(
            () -> slots.run(TWO, rig.deadline(), () -> new ArtAnswer.Image(ArtRig.PNG)));
        Eventually.await("one request waits for the global slot", () -> slots.slotWaiters() == 1);

        assertThat(slots.run(THREE, rig.deadline(), () -> new ArtAnswer.Image(ArtRig.PNG))).isEqualTo(ArtAnswer.BUSY);

        release.countDown();
        assertThat(held.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(slots.sourcesHeld()).isZero();
        assertThat(slots.slotWaiters()).isZero();
    }

    @Test
    void aThreadInterruptedWhileWaitingForTheGlobalSlotIsBusyStaysInterruptedAndKeepsNoSlot() throws Exception {
        FetchSlots slots = oneGlobalSlot(16);
        Future<ArtAnswer> held = holdTheGlobalSlot(slots);
        Thread.currentThread().interrupt();
        try {
            assertThat(slots.run(TWO, rig.deadline(), () -> new ArtAnswer.Image(ArtRig.PNG)))
                .isEqualTo(ArtAnswer.BUSY);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }

        assertThat(slots.sourcesHeld()).as("only the holder's source is held").isEqualTo(1);
        assertThat(slots.slotWaiters()).isZero();
        release.countDown();
        assertThat(held.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
    }
}
