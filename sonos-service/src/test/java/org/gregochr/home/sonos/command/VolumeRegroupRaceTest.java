package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * Finding B8 (docs/H5-REVIEW.md): the volume lock is keyed by the coordinator read from the topology, and a link thread
 * changes that topology without T when a speaker is regrouped outside the service. Two commands for one member room
 * could then hold different volume locks, both pass the applied ledger's check, and the older write could land last.
 * Every schedule here is driven by gates and lock queues, never by time: the test holds a volume lock itself so that
 * a command is known to be waiting for it, regroups the speaker, and lets the command go.
 *
 * <p>Players 1 and 2 start in one group (1 coordinating), player 3 alone. Player 2 is then moved into player 3's group.
 */
class VolumeRegroupRaceTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final PlayerId THREE = FakeIds.player(3);

    private static SonosRig rig() {
        SonosRig rig = SonosRig.of(1, 2, 3);
        rig.sonos.publish(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        return rig;
    }

    private static void regroup(SonosRig rig, PlayerId player, PlayerId coordinator) {
        rig.sonos.publish(Topologies.moved(rig.sonos.topology().orElseThrow(), player, coordinator));
    }

    private static void await(CountDownLatch latch, String what) throws InterruptedException {
        if (!latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("Timed out waiting for " + what);
        }
    }

    /** Holds T for reading and the volume lock of {@code player} on a thread of its own until it is told to stop. */
    private static final class VolumeHolder implements AutoCloseable {

        private final CountDownLatch holding = new CountDownLatch(1);
        private final CountDownLatch stop = new CountDownLatch(1);
        private final Thread thread;

        VolumeHolder(SonosRig rig, PlayerId player) throws InterruptedException {
            Duration patience = Duration.ofSeconds(60);
            thread = Thread.ofVirtual().start(() -> {
                try {
                    rig.locks.underTopologyRead(rig.time.after(patience), () -> rig.locks.underVolume(player,
                        rig.time.after(patience), () -> {
                            holding.countDown();
                            await(stop, "the holder to be told to stop");
                            return null;
                        }));
                } catch (HouseholdLocks.LockWaitException | InterruptedException e) {
                    throw new AssertionError(e);
                }
            });
            await(holding, "the holder to take the volume lock");
        }

        @Override
        public void close() throws InterruptedException {
            stop.countDown();
            thread.join();
        }
    }

    @Test
    void anOlderGroupWriteThatReachesAMemberRegroupedBeforeItsLockDoesNotLandAfterTheNewerSetVolume()
        throws Exception {
        try (SonosRig rig = rig()) {
            CountDownLatch groupWriteReached = new CountDownLatch(1);
            CountDownLatch letGroupWriteLand = new CountDownLatch(1);
            rig.sonos.onCall(call -> {
                if (call.equals("setVolume(2,40)")) {
                    groupWriteReached.countDown();
                    try {
                        await(letGroupWriteLand, "the older group write to be let go");
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            Duration patience = Duration.ofSeconds(60);

            // The group volume (older) plans for the group {1, 2}, passes its check of the group, and waits for the
            // volume lock of player 1. Player 2 is then moved to player 3's group.
            CommandId older = rig.locks.underTopologyRead(rig.time.after(patience),
                () -> rig.locks.underVolume(ONE, rig.time.after(patience), () -> {
                    CommandId queued = rig.commands.groupVolume("room_1", Bodies.value(40), SonosRig.CLIENT);
                    Eventually.await("the group volume to wait for the volume lock of player 1",
                        () -> rig.locks.volumeQueueLength(ONE) == 1);
                    regroup(rig, TWO, THREE);
                    return queued;
                }));
            // Without the re-check the group volume now holds the lock of player 1 and is held at its write of
            // player 2, which is no longer in that group, having passed the ledger's check; with it, it ends here.
            Eventually.await("the group volume to reach its write of player 2, or to end",
                () -> groupWriteReached.getCount() == 0 || rig.outcomeOf(older) != null);
            CommandId newer = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            assertThat(rig.await(newer).outcome()).isInstanceOf(Outcome.Succeeded.class);
            letGroupWriteLand.countDown();
            Outcome olderOutcome = rig.await(older).outcome();

            assertThat(rig.sonos.volumeNow(2)).as("the speaker ends with the newer command's volume").isEqualTo(10);
            assertThat(problem(olderOutcome).extensions()).containsEntry("reason", "group-changed");
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,40)");
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    @Test
    void aSetVolumeThatTookTheLockOfAGroupThePlayerLeftTakesTheLockOfItsNewGroupAndWritesOnce()
        throws Exception {
        try (SonosRig rig = rig()) {
            Duration patience = Duration.ofSeconds(60);
            CommandId set = rig.locks.underTopologyRead(rig.time.after(patience),
                () -> rig.locks.underVolume(ONE, rig.time.after(patience), () -> {
                    CommandId queued = rig.commands.setVolume("room_2", Bodies.value(25), SonosRig.CLIENT);
                    Eventually.await("the set-volume to wait for the volume lock of player 1",
                        () -> rig.locks.volumeQueueLength(ONE) == 1);
                    regroup(rig, TWO, THREE);
                    return queued;
                }));

            assertThat(rig.await(set).outcome())
                .isEqualTo(new Outcome.Succeeded(false, new VolumeValue(25)));
            assertThat(rig.sonos.calls()).containsOnlyOnce("setVolume(2,25)");
            assertThat(rig.sonos.volumeNow(2)).isEqualTo(25);
            assertThat(rig.locks.holdsNothing()).isTrue();
            assertThat(rig.checks.violations()).isEmpty();
        }
    }

    @Test
    void aSetVolumeWhoseGroupChangesAgainWhileItWaitsForTheNewLockEndsAsGroupChangedAndWritesNothing()
        throws Exception {
        try (SonosRig rig = rig(); VolumeHolder holdingThree = new VolumeHolder(rig, THREE)) {
            Duration patience = Duration.ofSeconds(60);
            CommandId set = rig.locks.underTopologyRead(rig.time.after(patience),
                () -> rig.locks.underVolume(ONE, rig.time.after(patience), () -> {
                    CommandId queued = rig.commands.setVolume("room_2", Bodies.value(25), SonosRig.CLIENT);
                    Eventually.await("the set-volume to wait for the volume lock of player 1",
                        () -> rig.locks.volumeQueueLength(ONE) == 1);
                    regroup(rig, TWO, THREE);
                    return queued;
                }));
            // It has found that player 2 left player 1's group and now waits for the lock of player 3's group, which
            // the holder has. Player 2 leaves that group as well.
            Eventually.await("the set-volume to wait for the volume lock of player 3",
                () -> rig.locks.volumeQueueLength(THREE) == 1);
            regroup(rig, TWO, null);
            holdingThree.close();

            var problem = problem(rig.await(set).outcome());
            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "group-changed");
            assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume"));
            assertThat(rig.locks.holdsNothing()).isTrue();
        }
    }
}
