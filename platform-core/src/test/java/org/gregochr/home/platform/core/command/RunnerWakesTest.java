package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;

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
        try (QueueLocks.Held _ = QueueLocks.hold(rig.h.queues, lounge)) {
            rig.advance(Duration.ofSeconds(61));
            assertThat(RunnerWakes.passIsComplete(rig.runner)).as("the end is due and the lock is held").isFalse();
            assertThat(rig.points).as("so no point was queued").isEmpty();
        }

        assertThat(RunnerWakes.passIsComplete(rig.runner)).isTrue();
    }

    @Test
    void aPassWithNothingDueIsComplete() {
        assertThat(RunnerWakes.passIsComplete(rig.runner)).isTrue();
    }

    @Test
    void aRampThePacerChoseButWhoseLockWasBusyIsHandedBackToThePacer() throws InterruptedException {
        try (QueueLocks.Held _ = QueueLocks.hold(rig.h.queues, lounge)) {
            rig.advance(Duration.ofSeconds(61));
            assertThat(RunnerWakes.passIsComplete(rig.runner)).isFalse();
        }

        assertThat(rig.pacer.declined).isNotEmpty().allSatisfy(ramp -> assertThat(ramp.resource()).isEqualTo(lounge));
    }

    @Test
    void aStepThatFellDueWhileTheOneBeforeWasStillInFlightIsNotSettledUntilItTooHasLanded() {
        rig.pacer.next = ramp -> Optional.of(ramp.startTick());
        assertThat(RunnerWakes.stepsSettled(rig.runner, rig.h.queues)).as("the pass issues a step").isFalse();
        assertThat(RunnerWakes.stepInFlight(rig.h.queues)).as("the worker has not run it").isTrue();
        assertThat(RunnerWakes.passIsComplete(rig.runner)).as("a pass alone says nothing is left undone").isTrue();
        assertThat(RunnerWakes.stepsSettled(rig.runner, rig.h.queues)).isFalse();

        rig.h.runNext("lounge");

        assertThat(RunnerWakes.stepInFlight(rig.h.queues)).isFalse();
        assertThat(RunnerWakes.stepsSettled(rig.runner, rig.h.queues)).as("the step still due is issued").isFalse();
        rig.pacer.next = ramp -> Optional.empty();
        rig.h.runNext("lounge");
        assertThat(rig.points).hasSize(2);
        assertThat(RunnerWakes.stepsSettled(rig.runner, rig.h.queues)).isTrue();
    }

    @Test
    void aRampServedIsNotHandedBack() {
        rig.advance(Duration.ofSeconds(61));
        RunnerWakes.passIsComplete(rig.runner);

        assertThat(rig.pacer.declined).isEmpty();
    }
}
