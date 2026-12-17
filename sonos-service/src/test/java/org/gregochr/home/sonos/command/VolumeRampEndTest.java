package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The end of a ramp that pauses the room (docs/STEP-9.md 2.4, 2.5): every way the end is taken checks that the group is
 * still the rooms the ramp tracks and that no command has overridden it, and a pause that is tried again is not made
 * once the room has been seen stopped since the first try.
 */
class VolumeRampEndTest {

    private static final String SLEEP = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""";
    private static final String FLAT_SLEEP = """
        {"rampKey":"flat","curve":"linear","to":40,"durationMs":3000,"thenOff":true}""";

    private SonosRig rig;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2, 3);
        rig.sonos.publish(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        for (int room = 1; room <= 3; room++) {
            rig.sonos.volumeOf(room, 40);
            rig.sonos.report(room, Bodies.volume(40));
        }
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private CommandId post(String body) {
        String key = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        return rig.commands.ramp(key, Bodies.json(body), SonosRig.CLIENT);
    }

    private Optional<RampView> view() {
        return rig.queues.ledger().ramp(rig.room(1));
    }

    private void installed() {
        Eventually.await("the ramp to be installed", () -> view().isPresent());
    }

    private long pauses() {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("pause(")).count();
    }

    /** Runs the ramp to its end, whose write lands and whose pause does not answer: the end is then tried again. */
    private CommandId toAPauseThatDidNotAnswer() {
        rig.sonos.failAlways(Step.PAUSE, new CallResult.TimedOut<>(Step.PAUSE, true));
        CommandId ramp = post(SLEEP);
        installed();
        RampPump.advance(rig, 1, 21);
        Eventually.await("the pause to have been tried", () -> pauses() >= 1);
        return ramp;
    }

    @Test
    void aGroupThatChangesAfterTheEndWroteAndBeforeTheRetriedPauseIsNotPausedOnItsNewCoordinator() throws Exception {
        CommandId ramp = toAPauseThatDidNotAnswer();
        long before = pauses();
        rig.sonos.healAll();

        rig.sonos.publish(Topologies.groups(3, new int[] {3, 1, 2}));
        RampPump.advance(rig, 1, 3);

        assertThat(pauses()).as("the retry did not pause the group that room 3 now coordinates").isEqualTo(before);
        assertThat(rig.sonos.calls()).doesNotContain("pause(3)");
        assertThat(rig.await(ramp).outcome()).isNotNull();
    }

    @Test
    void aPauseTheSpeakerRefusesIsNeverSentToTheCoordinatorAFreshReadFindsAndTheEndIsCheckedAgain()
        throws Exception {
        // A direct read of the household, which only a redirect after a refusal would make, finds room 3 coordinating
        // the group; the link's cache, which the end reads, still has room 1 coordinating it.
        rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.groups(3, new int[] {3, 1, 2})));
        rig.sonos.failAlways(Step.PAUSE, 1, new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PAUSE));
        CommandId ramp = post(SLEEP);
        installed();
        RampPump.advance(rig, 1, 21);
        Eventually.await("the pause to have been refused", () -> pauses() >= 1);
        assertThat(rig.sonos.calls()).as("the refusal was not followed to another coordinator")
            .doesNotContain("pause(3)");
        long before = pauses();

        rig.sonos.publish(Topologies.groups(3, new int[] {3, 1, 2}));
        RampPump.advance(rig, 1, 3);

        assertThat(pauses()).as("once the group changed the end pauses nothing").isEqualTo(before);
        assertThat(rig.sonos.calls()).doesNotContain("pause(3)");
        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
    }

    @Test
    void aPauseThatLandedThenAPlayByTheUserIsNotPausedAgainByTheRetry() throws Exception {
        CommandId ramp = toAPauseThatDidNotAnswer();
        long before = pauses();
        rig.sonos.healAll();

        rig.sonos.report(1, Bodies.transport(TransportState.PAUSED));
        rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));
        RampPump.advance(rig, 1, 3);

        assertThat(pauses()).as("the room was seen stopped, so the user's play is left alone").isEqualTo(before);
        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
    }

    @Test
    void aRoomSeenStoppedWhileTheRetriedEndWaitsForTheCoordinatorsLockIsNotPaused() throws Exception {
        CommandId ramp = toAPauseThatDidNotAnswer();
        long before = pauses();
        rig.sonos.healAll();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            try {
                rig.locks.underCoordinator(FakeIds.player(1), Deadline.after(Ticker.system(), TestPatience.NETWORK),
                    () -> {
                        held.countDown();
                        return release.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS);
                    });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (HouseholdLocks.LockWaitException e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(held.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        try {
            rig.scheduler.advance(Duration.ofSeconds(1));
            Eventually.await("the retried end to wait for the coordinator's lock",
                () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(1)) == 1);

            // The user stops the room, and starts something else, while the retry waits.
            rig.sonos.report(1, Bodies.transport(TransportState.PAUSED));
        } finally {
            release.countDown();
        }

        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(pauses()).as("the room was seen stopped, so the retry leaves the user's playback alone")
            .isEqualTo(before);
    }

    @Test
    void aMembersSetVolumeThatLandsWhileTheRetriedEndWaitsForTheCoordinatorsLockEndsItDoneWithNoPause()
        throws Exception {
        CommandId ramp = toAPauseThatDidNotAnswer();
        long before = pauses();
        rig.sonos.healAll();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            try {
                rig.locks.underCoordinator(FakeIds.player(1), Deadline.after(Ticker.system(), TestPatience.NETWORK),
                    () -> {
                        held.countDown();
                        return release.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS);
                    });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (HouseholdLocks.LockWaitException e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(held.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        try {
            rig.scheduler.advance(Duration.ofSeconds(1));
            Eventually.await("the retried end to wait for the coordinator's lock",
                () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(1)) == 1);

            // A set-volume on a member lands now. The end's own check of the members is behind it, and past the
            // commit point the set-volume cannot cancel the ramp, so it writes.
            rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, Long.MAX_VALUE / 2);
        } finally {
            release.countDown();
        }

        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(pauses()).as("a member was written since the ramp's base, so the retry pauses nothing")
            .isEqualTo(before);
    }

    @Test
    void aPauseThatDidNotAnswerAndNothingStoppedTheRoomIsTriedAgainUntilItLands() throws Exception {
        CommandId ramp = toAPauseThatDidNotAnswer();
        long before = pauses();
        rig.sonos.healAll();

        RampPump.advance(rig, 1, 3);

        assertThat(pauses()).isGreaterThan(before);
        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
    }

    @Test
    void aRampThatGoesNowhereAndPausesEndsCancelledWithNoPauseWhenTheGroupChanged() throws Exception {
        CommandId ramp = post(FLAT_SLEEP);
        installed();

        rig.sonos.publish(Topologies.groups(3, new int[] {3, 1, 2}));
        RampPump.advance(rig, 1, 4);

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.EXTERNAL_CHANGE));
        assertThat(pauses()).isZero();
    }

    @Test
    void aRampThatGoesNowhereAndPausesPausesTheGroupItTracks() throws Exception {
        CommandId ramp = post(FLAT_SLEEP);
        installed();

        RampPump.advance(rig, 1, 4);

        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.sonos.calls()).contains("pause(1)");
        assertThat(List.copyOf(rig.sonos.calls())).noneMatch(call -> call.startsWith("setVolume("));
    }
}
