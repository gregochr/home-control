package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The queue's lock helpers, its closing and the ramp link, as the ramp runner and the ledger use them. */
class RampQueueLockTest {

    private static final long PATIENCE_SECONDS = TestPatience.SECONDS;

    private RampRig rig;
    private ResourceQueue queue;
    private CommandId ramp;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        queue = rig.h.queues.requireQueue(QueueHarness.room("lounge"));
    }

    private void installDusk() {
        ResourceId kitchen = QueueHarness.room("kitchen");
        ramp = rig.install("lounge", new RampSpec("dusk", "dusk-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000),
            false, Set.of(kitchen), List.of()));
    }

    private <T> T locked(ResourceQueue target, Supplier<T> change) {
        return target.underLock(change);
    }

    @Test
    void aDeferredFollowUpThatThrowsIsLoggedAndTheLockIsStillReleased() {
        locked(queue, () -> {
            queue.lane().defer(() -> {
                throw new IllegalStateException("a follow-up failed");
            });
            return Boolean.TRUE;
        });

        assertThat(locked(queue, () -> Boolean.TRUE)).isTrue();
    }

    @Test
    void aTimedLockAttemptGivesUpWhenTheLockIsHeldAndWhenInterrupted() throws InterruptedException {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Thread.ofVirtual().start(() -> locked(queue, () -> {
            held.countDown();
            await(release);
            return Boolean.TRUE;
        }));
        assertThat(held.await(PATIENCE_SECONDS, TimeUnit.SECONDS)).isTrue();

        assertThat(queue.tryUnderLock(1_000, () -> Boolean.TRUE)).as("timed out").isEmpty();
        assertThat(queue.tryUnderLock(0, () -> Boolean.TRUE)).as("not free").isEmpty();
        Thread.currentThread().interrupt();
        assertThat(queue.tryUnderLock(Duration.ofSeconds(1).toNanos(), () -> Boolean.TRUE)).as("interrupted")
            .isEmpty();
        assertThat(Thread.interrupted()).as("the interrupt is kept").isTrue();

        release.countDown();
        Bounded.join(holder);
        assertThat(queue.tryUnderLock(1_000, () -> Boolean.TRUE)).contains(Boolean.TRUE);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(PATIENCE_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aPointForAClosedQueueIsNotAcceptedAndTheCallStillReportsTheLockWasHad() {
        installDusk();
        RampPoint step = RampPoint.of(ramp, 0, RampPoint.Kind.STEP);
        queue.abort(Deadline.after(rig.h.deps.ticker(), Duration.ofSeconds(1)));

        assertThat(new RampOps(queue).tryEnqueuePoint(step)).isTrue();
        assertThat(queue.lane().noPoints()).isTrue();
    }

    @Test
    void theLinkOfAServiceWithNoRunnerIsNeverStoppedAndIgnoresAPoke() {
        QueueHarness bare = new QueueHarness("lounge");

        assertThat(bare.queues.rampLink().stopped()).isFalse();
        assertThat(bare.queues.rampLink().anyRamp()).isFalse();
        bare.queues.rampLink().poke();
    }

    @Test
    void theWatchIsAskedOnlyOfARampThatHasLandedACallAndIsNotAtItsEnd() {
        RampLink link = rig.h.queues.rampLink();
        rig.watch.watched = WatchResult.OBSERVED;
        ActiveRamp unarmed = ActiveRampTest.ramp(0);
        assertThat(link.judge(null, null, unarmed.view())).as("no call has landed").isEqualTo(WatchResult.NONE);

        ActiveRamp armed = ActiveRampTest.ramp(0);
        armed.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false, ActiveRampTest.landed(70, false, 1)), 1);
        assertThat(link.judge(null, null, armed.view())).isEqualTo(WatchResult.OBSERVED);
        armed.endTaken();
        assertThat(link.judge(null, null, armed.view())).as("at its end").isEqualTo(WatchResult.NONE);
    }
}
