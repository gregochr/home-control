package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RunnerWakes;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A regroup is published by the link without the topology lock, so the group a point read under T can be stale once
 * the point has waited for the coordinator's volume lock, a room's own write lock or the coordinator's lock for the
 * pause. Each lock is held here from another thread, the point is seen parked at it, and only then is the group
 * changed: the point must write and pause nothing more, and end the ramp {@code external-change}.
 */
class VolumeRampRegroupWaitTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";
    private static final String SLEEP = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""";

    private SonosRig rig;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2, 3);
        for (int room = 1; room <= 3; room++) {
            rig.sonos.volumeOf(room, 40);
            rig.sonos.report(room, Bodies.volume(40));
        }
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    /**
     * Installs the ramp and lets its start point, due at once, write every room and finish before a lock is held or the
     * clock moves: left queued, it would race the test's clock step and write whatever level the curve had by then.
     * Its calls are then forgotten, so that each test sees only those of the point it parks.
     */
    private CommandId post(String body) {
        String key = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        CommandId ramp = rig.commands.ramp(key, Bodies.json(body), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(rig.room(1)).isPresent());
        RampPump.settle(rig, 1);
        assertThat(volumeCalls()).as("the start point")
            .containsExactlyInAnyOrder("setVolume(1,40)", "setVolume(2,40)", "setVolume(3,40)");
        rig.sonos.clearCalls();
        return ramp;
    }

    /** What a lock hold takes, from another thread. */
    @FunctionalInterface
    private interface Take {

        void under(HouseholdLocks locks, Deadline deadline, HouseholdLocks.Body<Boolean> body) throws Exception;
    }

    /** Holds a lock from another thread until it is released. */
    private final class Hold implements AutoCloseable {

        private final CountDownLatch held = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        Hold(Take take) throws InterruptedException {
            Thread.ofVirtual().start(() -> {
                try {
                    take.under(rig.locks, Deadline.after(Ticker.system(), TestPatience.NETWORK), () -> {
                        held.countDown();
                        return release.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS);
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            assertThat(held.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        }

        @Override
        public void close() {
            release.countDown();
        }
    }

    private Hold volumeOf(int room) throws InterruptedException {
        return new Hold((locks, deadline, body) -> locks.underVolume(FakeIds.player(room), deadline, body));
    }

    private Hold coordinator(int room) throws InterruptedException {
        return new Hold((locks, deadline, body) -> locks.underCoordinator(FakeIds.player(room), deadline, body));
    }

    private Hold writeOf(int room) throws InterruptedException {
        return new Hold((locks, deadline, body) -> locks.underTopologyRead(deadline,
            () -> locks.underVolumeWrite(FakeIds.player(room), deadline, body)));
    }

    /** Room 3 leaves the group, published as the link does it: with no lock taken. */
    private void room3Leaves() {
        rig.sonos.publish(Topologies.groups(5, new int[] {1, 2}, new int[] {3}));
    }

    private List<String> volumeCalls() {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).toList();
    }

    private void assertCancelledAsAnExternalChange(CommandId ramp) throws Exception {
        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.EXTERNAL_CHANGE));
    }

    private void takeTheNextPoint(Duration at) {
        rig.scheduler.advance(at);
        Eventually.await("the runner's pass to leave nothing undone", () -> RunnerWakes.passIsComplete(rig.ramps));
    }

    @Test
    void aStepWritesNothingWhenTheGroupChangedWhileItWaitedForTheVolumeLock() throws Exception {
        CommandId ramp = post(LINEAR);
        try (Hold hold = volumeOf(1)) {
            takeTheNextPoint(Duration.ofSeconds(2));
            Eventually.await("the point to be waiting for the volume lock",
                () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);
            room3Leaves();
            hold.close();
            assertCancelledAsAnExternalChange(ramp);
        }

        assertThat(volumeCalls()).as("nothing was written to the room that left, or to any other").isEmpty();
    }

    @Test
    void aStepStopsWhenTheGroupChangedWhileItWaitedForARoomsWriteLock() throws Exception {
        CommandId ramp = post(LINEAR);
        try (Hold hold = writeOf(2)) {
            takeTheNextPoint(Duration.ofSeconds(2));
            Eventually.await("the point to be waiting for room 2's write lock",
                () -> rig.locks.probe().volumeWriteQueueLength(FakeIds.player(2)) == 1);
            room3Leaves();
            hold.close();
            assertCancelledAsAnExternalChange(ramp);
        }

        assertThat(volumeCalls()).as("room 1 was written before the change; nothing after it")
            .containsExactly("setVolume(1,38)");
    }

    @Test
    void anEndWritesNothingWhenTheGroupChangedWhileItWaitedForTheVolumeLock() throws Exception {
        CommandId ramp = post(LINEAR);
        RampPump.advance(rig, 1, 19);
        int before = volumeCalls().size();
        try (Hold hold = volumeOf(1)) {
            takeTheNextPoint(Duration.ofSeconds(1));
            Eventually.await("the end to be waiting for the volume lock",
                () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);
            room3Leaves();
            hold.close();
            assertCancelledAsAnExternalChange(ramp);
        }

        assertThat(volumeCalls()).hasSize(before);
        assertThat(rig.sonos.calls()).doesNotContain("setVolume(3,20)");
    }

    @Test
    void anEndDoesNotPauseWhenTheGroupChangedWhileItWaitedForTheCoordinatorsLock() throws Exception {
        CommandId ramp = post(SLEEP);
        try (Hold hold = coordinator(1)) {
            RampPump.advance(rig, 1, 19);
            takeTheNextPoint(Duration.ofSeconds(1));
            Eventually.await("the end to be waiting for the coordinator's lock to pause",
                () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(1)) == 1);
            room3Leaves();
            hold.close();
            assertCancelledAsAnExternalChange(ramp);
        }

        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("pause("));
    }

    /** Cancels the ramp; what is returned completes once the point that was running has finished. */
    private CompletableFuture<Void> cancelWhileParked(CommandId ramp) {
        return rig.queues.ledger().cancelInstalledRamp(rig.room(1), ramp, CancelReason.PAUSED, null,
            OptionalLong.empty());
    }

    /**
     * The cancel is settled when it is made, so the ramp's outcome says nothing of the point that was parked: what
     * the point did is known only once it has finished, which the cancel's own future waits for.
     */
    private void assertCancelledAndTheParkedPointFinished(CommandId ramp, CompletableFuture<Void> cancel)
        throws Exception {
        cancel.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Cancelled.class);
    }

    @Test
    void aStepWritesNothingWhenTheRampWasCancelledWhileItWaitedForTheVolumeLock() throws Exception {
        CommandId ramp = post(LINEAR);
        try (Hold hold = volumeOf(1)) {
            takeTheNextPoint(Duration.ofSeconds(2));
            Eventually.await("the point to be waiting for the volume lock",
                () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);
            CompletableFuture<Void> cancel = cancelWhileParked(ramp);
            hold.close();
            assertCancelledAndTheParkedPointFinished(ramp, cancel);
        }

        assertThat(volumeCalls()).isEmpty();
    }

    @Test
    void aStepWritesNothingWhenTheRampWasCancelledWhileItWaitedForARoomsWriteLock() throws Exception {
        CommandId ramp = post(LINEAR);
        try (Hold hold = writeOf(1)) {
            takeTheNextPoint(Duration.ofSeconds(2));
            Eventually.await("the point to be waiting for room 1's write lock",
                () -> rig.locks.probe().volumeWriteQueueLength(FakeIds.player(1)) == 1);
            CompletableFuture<Void> cancel = cancelWhileParked(ramp);
            hold.close();
            assertCancelledAndTheParkedPointFinished(ramp, cancel);
        }

        assertThat(volumeCalls()).as("the point had read the ramp before the wait, and must not write after it")
            .isEmpty();
    }

    @Test
    void anEndDoesNotPauseWhenTheRampWasCancelledWhileItWaitedForTheCoordinatorsLock() throws Exception {
        CommandId ramp = post(SLEEP);
        try (Hold hold = coordinator(1)) {
            RampPump.advance(rig, 1, 19);
            takeTheNextPoint(Duration.ofSeconds(1));
            Eventually.await("the end to be waiting for the coordinator's lock to pause",
                () -> rig.locks.probe().coordinatorQueueLength(FakeIds.player(1)) == 1);
            CompletableFuture<Void> cancel = cancelWhileParked(ramp);
            hold.close();
            assertCancelledAndTheParkedPointFinished(ramp, cancel);
        }

        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("pause("));
    }
}
