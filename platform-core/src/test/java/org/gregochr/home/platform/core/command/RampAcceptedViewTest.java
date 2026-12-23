package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@code rampAccepted} is read from the queue's published view, without its lock: a caller that must not wait sees
 * every ramp from the moment its command is accepted.
 */
class RampAcceptedViewTest {

    private RampRig rig;
    private ResourceId lounge;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge");
        lounge = QueueHarness.room("lounge");
    }

    private void enqueueRamp() {
        rig.h.enqueue("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
    }

    /** Asked on a thread of its own, so that an answer that waits for the lock fails the test instead of hanging. */
    private boolean acceptedFromOutside() throws Exception {
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        Thread.ofPlatform().daemon().start(() -> answer.complete(rig.h.queues.ledger().reads(lounge).rampAccepted()));
        return answer.get(TestPatience.NETWORK.toNanos(), TimeUnit.NANOSECONDS);
    }

    @Test
    void anAcceptedRampIsSeenAsSoonAsItsEnqueueHasReturned() throws Exception {
        assertThat(acceptedFromOutside()).isFalse();

        enqueueRamp();

        assertThat(acceptedFromOutside()).isTrue();
    }

    @Test
    void itIsAnsweredWhileTheQueueLockIsHeld() throws Exception {
        enqueueRamp();

        try (QueueLocks.Held held = QueueLocks.hold(rig.h.queues, lounge)) {
            assertThat(acceptedFromOutside()).isTrue();
        }
    }

    /**
     * The queue reads the ticker inside the critical sections that take the command off the queue and that install the
     * ramp, after each has changed what it holds and before it publishes: a reader there must still find the ramp.
     */
    @Test
    void aRampIsNeverMissingWhileItGoesFromQueuedToRunningToInstalled() {
        enqueueRamp();
        List<Boolean> seen = new CopyOnWriteArrayList<>();
        rig.h.clock.tickWith(() -> {
            seen.add(rig.h.queues.ledger().reads(lounge).rampAccepted());
            return 0L;
        });

        rig.h.runNext("lounge");

        assertThat(seen).isNotEmpty().containsOnly(true);
        assertThat(rig.ramp("lounge")).isPresent();
        assertThat(rig.h.queues.ledger().reads(lounge).rampAccepted()).isTrue();
    }
}
