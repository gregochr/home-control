package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** A lock wait that runs out, and the time a device call is given. */
class ExecutorDeadlineTest {

    /** Runs {@code spec} on room 1 while another thread holds the topology write lock, with no time to wait. */
    private static Problem lockWaitProblem(SonosSpec spec) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = Thread.ofVirtual().start(() -> {
                try {
                    rig.locks.underTopologyWrite(rig.time.after(Duration.ofSeconds(60)), () -> {
                        held.countDown();
                        release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                        return null;
                    });
                } catch (HouseholdLocks.LockWaitException | InterruptedException e) {
                    throw new AssertionError(e);
                }
            });
            assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();

            Problem problem = problem(rig.runUntil(1, spec, Duration.ZERO));

            release.countDown();
            holder.join(Duration.ofSeconds(TestPatience.SECONDS));
            assertThat(holder.isAlive()).as("the thread holding the lock has ended").isFalse();
            assertThat(rig.sonos.calls()).isEmpty();
            return problem;
        }
    }

    @Test
    void aLockWaitThatRunsOutIsATimeoutNamingTheLock() throws Exception {
        Problem problem = lockWaitProblem(new TransportSpec(Action.PLAY));

        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(problem.extensions()).containsEntry("reason", "lock-wait").containsEntry("failedStep", "lock")
            .doesNotContainKeys("room", "favourite");
    }

    @Test
    void aFavouritePlayThatTimesOutWaitingForALockNamesTheRoomAndTheFavourite() throws Exception {
        Problem problem = lockWaitProblem(new FavouriteSpec("fav_a", "FV:1", null, null));

        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(problem.extensions()).containsEntry("reason", "lock-wait").containsEntry("failedStep", "lock")
            .containsEntry("room", "room_1").containsEntry("favourite", "fav_a");
    }

    @Test
    void aFavouritePlayThatWritesFirstAndTimesOutWaitingForALockNamesTheRoomAndTheFavourite() throws Exception {
        Problem problem = lockWaitProblem(new FavouriteSpec("fav_a", "FV:1", List.of(), null));

        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(problem.extensions()).containsEntry("reason", "lock-wait").containsEntry("failedStep", "lock")
            .containsEntry("room", "room_1").containsEntry("favourite", "fav_a");
    }

    @Test
    void aStreamPlayThatTimesOutWaitingForALockNamesTheRoomOnly() throws Exception {
        Problem problem = lockWaitProblem(new StreamSpec(StreamUrls.target("https://h.example.com/a", "T"), null, null));

        assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(problem.extensions()).containsEntry("reason", "lock-wait").containsEntry("failedStep", "lock")
            .containsEntry("room", "room_1").doesNotContainKey("favourite");
    }

    @Test
    void aCallIsGivenFiveSecondsOrWhatIsLeftOfTheCommand() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.run(1, new TransportSpec(Action.PLAY));
            rig.runUntil(1, new TransportSpec(Action.PAUSE), Duration.ofSeconds(2));

            var calls = rig.sonos.callsWithDeadlines();
            assertThat(rig.time.momentOf(calls.get(0).deadline())).isEqualTo(rig.clock.instant().plusSeconds(5));
            assertThat(rig.time.momentOf(calls.get(1).deadline())).isEqualTo(rig.clock.instant().plusSeconds(2));
        }
    }
}
