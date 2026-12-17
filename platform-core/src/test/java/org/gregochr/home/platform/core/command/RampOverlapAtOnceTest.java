package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Two overlapping ramps whose starters both run before either installs: only the older is cancelled. */
class RampOverlapAtOnceTest {

    private final CountDownLatch entered = new CountDownLatch(2);
    private final CountDownLatch releaseKitchen = new CountDownLatch(1);
    private final CountDownLatch releaseLounge = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private RampRig rig;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        rig.rampExecutor = (command, context) -> {
            entered.countDown();
            park(context.resource().equals(QueueHarness.room("kitchen")) ? releaseKitchen : releaseLounge);
            return new Outcome.Ongoing(((RampSpec) command.spec()).startedBy(context, false));
        };
    }

    @AfterEach
    void letGo() {
        releaseKitchen.countDown();
        releaseLounge.countDown();
        threads.shutdownNow();
    }

    private static void park(CountDownLatch latch) {
        try {
            latch.await(TestPatience.SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Runs both starters, waits until both are inside, then lets the first finish, and so install, before the second
     * is let go.
     */
    private void bothStartersRunTogether(String firstRoom, CountDownLatch first, CountDownLatch second)
            throws InterruptedException {
        CompletableFuture<Boolean> one = CompletableFuture.supplyAsync(() -> rig.h.runNext(firstRoom), threads);
        CompletableFuture<Boolean> two = CompletableFuture.supplyAsync(() -> rig.h.runNext(
            firstRoom.equals("kitchen") ? "lounge" : "kitchen"), threads);
        assertThat(entered.await(TestPatience.SECONDS, TimeUnit.SECONDS)).as("both starters are running").isTrue();
        first.countDown();
        Bounded.result(one);
        second.countDown();
        Bounded.result(two);
    }

    @Test
    void theOlderOfTwoOverlappingRampsIsTheOnlyOneCancelledWhenItInstallsFirst() throws Exception {
        ResourceId kitchen = QueueHarness.room("kitchen");
        CommandId older = rig.h.enqueue("kitchen", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        CommandId newer = rig.h.enqueue("lounge", new RampSpec("wide", "wide-body",
            RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, Set.of(kitchen), List.of(kitchen)));

        bothStartersRunTogether("kitchen", releaseKitchen, releaseLounge);

        assertThat(rig.h.outcome(older)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, newer));
        assertThat(rig.ramp("kitchen")).isEmpty();
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(newer);
        assertThat(rig.runner.tracking()).isEqualTo(1);
    }

    @Test
    void theSameHoldsWhenTheNewerRampInstallsFirstWhileTheOlderStarterIsStillRunning() throws Exception {
        ResourceId kitchen = QueueHarness.room("kitchen");
        CommandId older = rig.h.enqueue("kitchen", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        CommandId newer = rig.h.enqueue("lounge", new RampSpec("wide", "wide-body",
            RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, Set.of(kitchen), List.of(kitchen)));

        bothStartersRunTogether("lounge", releaseLounge, releaseKitchen);

        assertThat(rig.h.outcome(older)).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, newer));
        assertThat(rig.ramp("lounge").orElseThrow().id()).isEqualTo(newer);
        assertThat(rig.ramp("kitchen")).isEmpty();
    }
}
