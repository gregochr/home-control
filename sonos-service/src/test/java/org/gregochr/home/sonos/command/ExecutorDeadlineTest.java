package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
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

    @Test
    void aLockWaitThatRunsOutIsATimeoutNamingTheLock() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            Thread holder = Thread.ofVirtual().start(() -> {
                try {
                    rig.locks.underTopologyWrite(rig.time.after(Duration.ofSeconds(60)), () -> {
                        held.countDown();
                        release.await(TestPatience.SECONDS, TimeUnit.SECONDS);
                        return null;
                    });
                } catch (HouseholdLocks.LockWaitException | InterruptedException e) {
                    throw new AssertionError(e);
                }
            });
            assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();

            Problem problem = problem(rig.runUntil(1, new TransportSpec(Action.PLAY), rig.clock.instant()));

            release.countDown();
            holder.join(Duration.ofSeconds(TestPatience.SECONDS));
            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(problem.extensions()).containsEntry("reason", "lock-wait").containsEntry("failedStep", "lock");
            assertThat(rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void aCallIsGivenFiveSecondsOrWhatIsLeftOfTheCommand() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.run(1, new TransportSpec(Action.PLAY));
            rig.runUntil(1, new TransportSpec(Action.PAUSE), rig.clock.instant().plusSeconds(2));

            var calls = rig.sonos.callsWithDeadlines();
            assertThat(rig.time.momentOf(calls.get(0).deadline())).isEqualTo(rig.clock.instant().plusSeconds(5));
            assertThat(rig.time.momentOf(calls.get(1).deadline())).isEqualTo(rig.clock.instant().plusSeconds(2));
        }
    }
}
