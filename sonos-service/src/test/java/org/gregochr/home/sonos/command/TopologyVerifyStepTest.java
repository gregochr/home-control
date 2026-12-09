package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.Condition;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RigTime;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The polls of a regroup's verifying reads are paced on the monotonic ticker, so a step of the wall clock, before the
 * command or while it waits between polls, changes neither when a poll happens nor whether the command's deadline or
 * the verify cap stops them. The rig's clock has a manual ticker coupled to it ({@code advance} moves both,
 * {@code jumpTo} only the wall clock), and every wait is driven by hand, so nothing here depends on a schedule.
 */
class TopologyVerifyStepTest {

    private static final String READ = "readTopology(1)";

    private final ManualTicker ticker = new ManualTicker();
    private SonosRig rig;

    /** Records what each wait was for, steps the wall clock as it begins, then lets the time pass. */
    private final class SteppingWaiter implements Waiter {

        private final Waiter advancing;
        private final Duration step;
        private final List<Duration> waits = new ArrayList<>();
        private int wakeEarly;
        private int giveUp;
        private int lateWake;

        SteppingWaiter(Duration step, int wakeEarly) {
            this.advancing = new AdvancingWaiter(rig.clock);
            this.step = step;
            this.wakeEarly = wakeEarly;
        }

        @Override
        public boolean awaitUntil(Condition condition, Deadline deadline) throws InterruptedException {
            waits.add(deadline.remaining());
            rig.clock.jumpTo(rig.clock.instant().plus(step));
            if (wakeEarly > 0) {
                wakeEarly--;
                return true;
            }
            if (giveUp > 0) {
                giveUp--;
                return false;
            }
            if (lateWake > 0) {
                lateWake--;
                advancing.awaitUntil(condition, deadline);
                return true;
            }
            return advancing.awaitUntil(condition, deadline);
        }
    }

    @BeforeEach
    void start() {
        rig = RigTime.stepping(ticker, 1, 2);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private Run run(Duration commandTime) {
        QueuedCommand command = new QueuedCommand(new TransportSpec(Action.PLAY), new CommandId(UUID.randomUUID()),
            rig.room(1), rig.clock.instant(), SonosRig.CLIENT);
        ExecutionContext context = ExecutionContext.of(null, null, rig.room(1), rig.clock,
            rig.clock.instant().plus(commandTime), rig.time.ticker());
        return Run.of(command, context, rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow());
    }

    private TopologyWork work(Waiter waiter, Duration verifyCap) {
        return new TopologyWork(rig.sonos, rig.states, () -> rig.queues, waiter, verifyCap);
    }

    private long reads() {
        return rig.sonos.calls().stream().filter(READ::equals).count();
    }

    private void stepWallClock(Duration by) {
        rig.clock.jumpTo(rig.clock.instant().plus(by));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void thePollsComeAtTheirOffsetsOnTheTickerWhateverTheWallClockDoesBetweenThem(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        Run run = run(Duration.ofSeconds(30));
        long start = rig.time.ticker().getAsLong();

        TopologyWork.Read read = work(waiter, Duration.ofSeconds(2)).verify(run, topology -> false);

        assertThat(read.settled()).isFalse();
        assertThat(waiter.waits).containsExactly(Duration.ofMillis(250), Duration.ofMillis(250),
            Duration.ofMillis(500), Duration.ofMillis(1000));
        assertThat(reads()).as("the first read and one after each of the four waits").isEqualTo(5);
        assertThat(rig.time.ticker().getAsLong() - start).isEqualTo(Duration.ofSeconds(2).toNanos());
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aSteppedClockBeforeTheVerifyChangesNothing(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ZERO, 0);
        stepWallClock(Duration.ofSeconds(seconds));
        Run run = run(Duration.ofSeconds(30));

        work(waiter, Duration.ofSeconds(2)).verify(run, topology -> false);

        assertThat(waiter.waits).containsExactly(Duration.ofMillis(250), Duration.ofMillis(250),
            Duration.ofMillis(500), Duration.ofMillis(1000));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aTopologyThatSettlesStopsThePollingAtOnce(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        Run run = run(Duration.ofSeconds(30));

        TopologyWork.Read read = work(waiter, Duration.ofSeconds(2)).verify(run, topology -> reads() >= 3);

        assertThat(read.settled()).isTrue();
        assertThat(waiter.waits).containsExactly(Duration.ofMillis(250), Duration.ofMillis(250));
        assertThat(reads()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aPollExactlyAtTheCommandDeadlineIsNotMade(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        stepWallClock(Duration.ofSeconds(seconds));
        Run run = run(Duration.ofMillis(250));

        work(waiter, Duration.ofSeconds(2)).verify(run, topology -> false);

        assertThat(waiter.waits).isEmpty();
        assertThat(reads()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aPollOneNanosecondBeforeTheCommandDeadlineIsMadeAndTheNextIsNot(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        stepWallClock(Duration.ofSeconds(seconds));
        Run run = run(Duration.ofMillis(250).plusNanos(1));
        long start = rig.time.ticker().getAsLong();

        work(waiter, Duration.ofSeconds(2)).verify(run, topology -> false);

        assertThat(waiter.waits).containsExactly(Duration.ofMillis(250));
        assertThat(reads()).isEqualTo(2);
        assertThat(rig.time.ticker().getAsLong() - start).isEqualTo(Duration.ofMillis(250).toNanos());
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aPollAtTheVerifyCapIsMadeAndOneNanosecondPastItIsNot(long seconds) throws Exception {
        SteppingWaiter atCap = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        work(atCap, Duration.ofMillis(250)).verify(run(Duration.ofSeconds(30)), topology -> false);
        assertThat(atCap.waits).containsExactly(Duration.ofMillis(250));
        assertThat(reads()).isEqualTo(2);

        SteppingWaiter pastCap = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        work(pastCap, Duration.ofMillis(250).minusNanos(1)).verify(run(Duration.ofSeconds(30)), topology -> false);
        assertThat(pastCap.waits).isEmpty();
        assertThat(reads()).as("one more read, and no poll").isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aWakeUpBeforeThePollIsDueWaitsAgainForTheTimeThatIsLeft(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 1);
        Run run = run(Duration.ofSeconds(30));
        long start = rig.time.ticker().getAsLong();

        work(waiter, Duration.ofMillis(250)).verify(run, topology -> false);

        assertThat(waiter.waits).as("the early wake-up, then the whole of the wait again")
            .containsExactly(Duration.ofMillis(250), Duration.ofMillis(250));
        assertThat(reads()).isEqualTo(2);
        assertThat(rig.time.ticker().getAsLong() - start).isEqualTo(Duration.ofMillis(250).toNanos());
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aFailedFirstReadEndsTheVerifyWithoutAWait(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        rig.sonos.readsAnswer(new CallResult.TimedOut<>(Step.READ_TOPOLOGY, true));

        TopologyWork.Read read = work(waiter, Duration.ofSeconds(2)).verify(run(Duration.ofSeconds(30)),
            topology -> false);

        assertThat(read.failure()).isNotNull();
        assertThat(waiter.waits).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aWaiterThatSaysTheTimeIsUpEndsThePauseWithoutWaitingAgain(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        waiter.giveUp = 1;

        work(waiter, Duration.ofSeconds(2)).verify(run(Duration.ofSeconds(30)), topology -> false);

        assertThat(waiter.waits).as("the first pause was given up without the ticker arriving, so it was not"
            + " repeated: the second wait is for the next poll, 500 ms on").containsExactly(Duration.ofMillis(250),
            Duration.ofMillis(500), Duration.ofMillis(500), Duration.ofMillis(1000));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aPollThatIsAlreadyDueWhenTheReadEndsIsMadeWithoutAWait(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        boolean[] slow = {true};

        work(waiter, Duration.ofSeconds(2)).verify(run(Duration.ofSeconds(30)), topology -> {
            if (slow[0]) {
                slow[0] = false;
                rig.clock.advance(Duration.ofMillis(300));
            }
            return false;
        });

        assertThat(waiter.waits).as("the first poll, due at 250 ms, had passed: no wait for it").containsExactly(
            Duration.ofMillis(200), Duration.ofMillis(500), Duration.ofMillis(1000));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aWakeUpThatComesWhenThePollIsDueEndsThePauseWithoutWaitingAgain(long seconds) throws Exception {
        SteppingWaiter waiter = new SteppingWaiter(Duration.ofSeconds(seconds), 0);
        waiter.lateWake = 1;

        work(waiter, Duration.ofSeconds(2)).verify(run(Duration.ofSeconds(30)), topology -> false);

        assertThat(waiter.waits).containsExactly(Duration.ofMillis(250), Duration.ofMillis(250),
            Duration.ofMillis(500), Duration.ofMillis(1000));
    }
}
