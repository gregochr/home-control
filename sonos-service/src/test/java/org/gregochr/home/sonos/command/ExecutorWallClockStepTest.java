package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RigTime;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A command's deadlines are on the monotonic ticker, so a step of the wall clock while it runs does not time it out
 * (a forward step used to make a lock wait that began after it look used up) or give it more time. The rig's clock
 * has a manual ticker coupled to it: {@code advance} moves both, {@code jumpTo} only the wall clock.
 */
class ExecutorWallClockStepTest {

    private final ManualTicker ticker = new ManualTicker();

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aCommandWhoseLockWaitBeginsAfterAStepOfTheWallClockIsNotTimedOut(long seconds) throws Exception {
        try (SonosRig rig = RigTime.stepping(ticker, 1)) {
            CountDownLatch held = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CompletableFuture<Void> holder = new CompletableFuture<>();
            Thread.ofVirtual().start(() -> {
                try {
                    rig.locks.underVolume(FakeIds.player(1), rig.time.after(Duration.ofSeconds(60)), () -> {
                        held.countDown();
                        release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                        return null;
                    });
                    holder.complete(null);
                } catch (Exception | AssertionError e) {
                    holder.completeExceptionally(e);
                }
            });
            assertThat(held.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
            CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());
            CommandId command = rig.commands.setVolume("room_1", Bodies.value(30), SonosRig.CLIENT);
            parked.awaitEntered();
            // The command's context, and so its deadline, exists; the wall clock steps; then it goes for the lock.
            rig.clock.jumpTo(rig.clock.instant().plusSeconds(seconds));
            parked.release();
            Eventually.await("the command to queue for the volume lock",
                () -> rig.locks.probe().volumeQueueLength(FakeIds.player(1)) == 1);
            release.countDown();

            assertThat(rig.await(command).outcome()).isInstanceOf(Outcome.Succeeded.class);
            holder.get(TestPatience.SECONDS, TimeUnit.SECONDS);
            assertThat(rig.sonos.calls()).contains("setVolume(1,30)");
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aStepOfTheWallClockBetweenTwoCallsLeavesTheSecondItsOwnFiveSeconds(long seconds) throws Exception {
        try (SonosRig rig = RigTime.stepping(ticker, 1)) {
            List<Duration> second = new ArrayList<>();
            rig.sonos.onCompoundPlay(deadlines -> {
                deadlines.next();
                rig.clock.jumpTo(rig.clock.instant().plusSeconds(seconds));
                rig.clock.advance(Duration.ofSeconds(1));
                second.add(deadlines.next().remaining());
            });

            rig.run(1, new FavouriteSpec("fav_a", "FV:2/1", null, null));

            assertThat(second).containsExactly(Duration.ofSeconds(5));
        }
    }
}
