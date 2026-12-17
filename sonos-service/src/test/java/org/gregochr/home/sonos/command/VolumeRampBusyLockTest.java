package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.command.QueueLocks;
import org.gregochr.home.platform.core.command.RunnerWakes;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Why a test that moves a ramp's manual clock must repeat the runner's pass: a pass that finds the room's queue lock
 * busy hands the ramp nothing and arms a retry a quarter of a second ahead, on a clock the test is not moving, so the
 * point that fell due is never queued (the stall that left a point waiting for 20 s). The lock is held here from
 * another thread at the exact moment the point falls due, so the case is forced and not left to the schedule.
 */
class VolumeRampBusyLockTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    private SonosRig rig;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        rig.sonos.volumeOf(1, 40);
        rig.sonos.volumeOf(2, 40);
        rig.sonos.report(1, Bodies.volume(40));
        rig.sonos.report(2, Bodies.volume(40));
        String lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        rig.commands.ramp(lounge, Bodies.json(LINEAR), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(rig.room(1)).isPresent());
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void aPointThatFallsDueWhileTheQueueLockIsBusyIsNotQueuedAndAPlainStepOfTheClockDoesNotFindItLater()
        throws Exception {
        try (QueueLocks.Held held = QueueLocks.hold(rig.queues, rig.room(1))) {
            rig.scheduler.advance(Duration.ofSeconds(2));
            assertThat(RunnerWakes.passIsComplete(rig.ramps)).as("the pass met the busy lock").isFalse();
            assertThat(held).isNotNull();
        }

        rig.scheduler.advance(Duration.ZERO);

        assertThat(rig.sonos.calls()).as("the retry is a quarter of a second ahead, so it has not run")
            .noneMatch(call -> call.startsWith("setVolume("));
    }

    @Test
    void thePumpRepeatsThePassAtTheSameTimeSoThePointIsWrittenOnceTheLockIsFree() throws Exception {
        try (QueueLocks.Held held = QueueLocks.hold(rig.queues, rig.room(1))) {
            rig.scheduler.advance(Duration.ofSeconds(2));
            assertThat(RunnerWakes.passIsComplete(rig.ramps)).isFalse();
            assertThat(held).isNotNull();
        }

        RampPump.settle(rig, 1);

        assertThat(rig.sonos.calls()).contains("setVolume(1,38)", "setVolume(2,38)");
    }
}
