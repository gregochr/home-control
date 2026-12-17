package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.ResourceId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The test helper that lets another module run the runner's pass by hand and tell a pass that left work undone. */
class RunnerWakesTest {

    private RampRig rig;
    private ResourceId lounge;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
    }

    @Test
    void aPassThatFindsTheQueueLockBusyIsNotCompleteAndIsCompleteOnceTheLockIsFree() throws InterruptedException {
        try (QueueLocks.Held held = QueueLocks.hold(rig.h.queues, lounge)) {
            rig.advance(Duration.ofSeconds(61));
            assertThat(RunnerWakes.passIsComplete(rig.runner)).as("the end is due and the lock is held").isFalse();
            assertThat(rig.points).as("so no point was queued").isEmpty();
            assertThat(held).isNotNull();
        }

        assertThat(RunnerWakes.passIsComplete(rig.runner)).isTrue();
    }

    @Test
    void aPassWithNothingDueIsComplete() {
        assertThat(RunnerWakes.passIsComplete(rig.runner)).isTrue();
    }

    @Test
    void aRampThePacerChoseButWhoseLockWasBusyIsHandedBackToThePacer() throws InterruptedException {
        try (QueueLocks.Held held = QueueLocks.hold(rig.h.queues, lounge)) {
            rig.advance(Duration.ofSeconds(61));
            assertThat(RunnerWakes.passIsComplete(rig.runner)).isFalse();
            assertThat(held).isNotNull();
        }

        assertThat(rig.pacer.declined).isNotEmpty().allSatisfy(ramp -> assertThat(ramp.resource()).isEqualTo(lounge));
    }

    @Test
    void aRampServedIsNotHandedBack() {
        rig.advance(Duration.ofSeconds(61));
        RunnerWakes.passIsComplete(rig.runner);

        assertThat(rig.pacer.declined).isEmpty();
    }
}
