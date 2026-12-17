package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.RunnerWakes;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A point that waits for the coordinator's volume lock (docs/STEP-9.md 2.3, 2.4) judges and writes from the ramp as it
 * is when the lock comes, not as it was when the point was taken: the lock is held here from another thread, the point
 * is seen parked at it, and only then does the test change what the point would have read.
 */
class VolumeRampLockWaitTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    private SonosRig rig;
    private CommandId ramp;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2, 3);
        for (int room = 1; room <= 3; room++) {
            rig.sonos.volumeOf(room, 40);
            rig.sonos.report(room, Bodies.volume(40));
        }
        String lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        ramp = rig.commands.ramp(lounge, Bodies.json(LINEAR), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> view().isPresent());
        RampPump.awaitTracked(rig, 1);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private Optional<RampView> view() {
        return rig.queues.ledger().ramp(rig.room(1));
    }

    /** Holds the volume lock of the group's coordinator from another thread until it is released. */
    private final class VolumeHold implements AutoCloseable {

        private final CountDownLatch held = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        VolumeHold() throws InterruptedException {
            Thread.ofVirtual().start(() -> {
                try {
                    rig.locks.underVolume(FakeIds.player(1), Deadline.after(Ticker.system(), TestPatience.NETWORK),
                        () -> {
                            held.countDown();
                            return release.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS);
                        });
                } catch (HouseholdLocks.LockWaitException e) {
                    throw new IllegalStateException(e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(held.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        }

        @Override
        public void close() {
            release.countDown();
        }
    }

    /** Takes the point and waits until it is parked at the held volume lock, past the read it made of the ramp. */
    private void pointParkedAtTheVolumeLock(Duration atTime) {
        rig.scheduler.advance(atTime);
        Eventually.await("the runner's pass to leave nothing undone", () -> RunnerWakes.passIsComplete(rig.ramps));
        Eventually.await("the point to be waiting for the volume lock",
            () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);
    }

    @Test
    void aNudgeThatTookTheVolumeLockWhileThePointWaitedRebasesTheRampAndDoesNotCancelIt() throws Exception {
        try (VolumeHold hold = new VolumeHold()) {
            pointParkedAtTheVolumeLock(Duration.ofSeconds(2));
            // What a nudge on room 3 has done by the time the point has the lock: it marked the rebase, wrote the
            // room and has not yet rebased the ramp. The point read the ramp before any of it.
            rig.queues.ledger().markRebase(rig.room(1), ramp, rig.room(3), new CommandId(UUID.randomUUID()));
            rig.queues.ledger().recordApplied(rig.room(3), SonosKinds.VOLUME, 1_000L);
            assertThat(view().orElseThrow().liveMark(rig.room(3), rig.time.ticker().getAsLong(), Long.MAX_VALUE))
                .as("the mark is on the ramp").isTrue();
            hold.close();
            RampPump.settle(rig, 1);
        }

        assertThat(view()).as("the ramp is not cancelled as overridden").isPresent();
        assertThat(rig.sonos.calls()).contains("setVolume(1,38)", "setVolume(2,38)")
            .doesNotContain("setVolume(3,38)");
    }

    @Test
    void aNudgeWithNoMarkIsStillAnOverrideForThePointThatWaited() throws Exception {
        try (VolumeHold hold = new VolumeHold()) {
            pointParkedAtTheVolumeLock(Duration.ofSeconds(2));
            rig.queues.ledger().recordApplied(rig.room(3), SonosKinds.VOLUME, 1_000L);
            hold.close();
            RampPump.settle(rig, 1);
        }

        Eventually.await("the ramp to be cancelled", () -> view().isEmpty());
    }

    @Test
    void aPointThatWaitedForTheLockWritesTheLevelOfTheCurveWhenItIsSentAndReportsThatLevelAndTime()
        throws Exception {
        long startTick = view().orElseThrow().startTick();
        try (VolumeHold hold = new VolumeHold()) {
            pointParkedAtTheVolumeLock(Duration.ofSeconds(2));
            rig.scheduler.advance(Duration.ofSeconds(3));
            hold.close();
            RampPump.settle(rig, 1);
        }

        assertThat(rig.sonos.calls()).contains("setVolume(1,36)", "setVolume(2,36)", "setVolume(3,36)")
            .doesNotContain("setVolume(1,38)", "setVolume(2,38)", "setVolume(3,38)");
        RampView after = view().orElseThrow();
        assertThat(after.aim()).as("the aim is the level that was sent").isEqualTo(36.0);
        assertThat(after.landsAtTick()).as("and it landed when it was sampled")
            .isEqualTo(startTick + Duration.ofSeconds(5).toNanos());
    }
}
