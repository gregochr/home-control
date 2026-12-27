package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** When a player is checked, on a manual clock and an executor run by hand. */
class SpeakerChecksTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final CheckExecutor executor = new CheckExecutor();
    private final Set<PlayerId> tracked = new HashSet<>(Set.of(ONE, TWO));
    private final List<PlayerId> checked = new ArrayList<>();
    private Function<PlayerId, String> check = player -> "found";
    private final SpeakerChecks<String> checks = new SpeakerChecks<>(clock.ticker(), scheduler, executor,
        tracked::contains, (player, started) -> {
            checked.add(player);
            return check.apply(player);
        });

    private void advance(long seconds) {
        scheduler.advance(Duration.ofSeconds(seconds));
    }

    private void advanceMillis(long millis) {
        scheduler.advance(Duration.ofMillis(millis));
    }

    @Test
    void aPlayerThatAppearsIsCheckedAtOnceAndEveryTenSecondsForTwoMinutesAndNoMore() {
        checks.appeared(ONE);
        assertThat(checked).containsExactly(ONE);
        advanceMillis(9999);
        assertThat(checked).hasSize(1);
        advanceMillis(1);
        assertThat(checked).hasSize(2);
        advance(110);
        assertThat(checked).hasSize(13);
        advance(600);
        assertThat(checked).hasSize(13);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aPlayerThatTurnsIsCheckedOftenForAFurtherTwoMinutes() {
        checks.appeared(ONE);
        advance(100);
        checks.turned(ONE);
        advance(120);
        assertThat(checked).hasSize(1 + 22);
        advance(600);
        assertThat(checked).hasSize(23);
        checks.turned(ONE);
        advance(10);
        assertThat(checked).hasSize(24);
    }

    @Test
    void requestsWithinTenSecondsOfTheLastStartBecomeOneTrailingCheckTenSecondsAfterIt() {
        checks.ask(ONE);
        assertThat(checked).hasSize(1);
        advance(3);
        checks.ask(ONE);
        checks.ask(ONE);
        advance(3);
        checks.ask(ONE);
        advanceMillis(3999);
        assertThat(checked).hasSize(1);
        advanceMillis(1);
        assertThat(checked).hasSize(2);
        advance(60);
        assertThat(checked).hasSize(2);
    }

    @Test
    void aRequestTenSecondsAfterTheLastStartRunsAtOnce() {
        checks.ask(ONE);
        advance(10);
        checks.ask(ONE);
        assertThat(checked).hasSize(2);
    }

    @Test
    void eachPlayerHasItsOwnSpacing() {
        checks.ask(ONE);
        checks.ask(TWO);
        assertThat(checked).containsExactly(ONE, TWO);
    }

    @Test
    void thereIsOneCheckAtATimeAndARequestDuringOneRunsAfterIt() {
        executor.hold();
        checks.ask(ONE);
        advance(15);
        checks.ask(ONE);
        checks.askAtOnce(ONE);
        assertThat(executor.waiting()).isEqualTo(1);
        executor.runOne();
        assertThat(executor.waiting()).isEqualTo(1);
        executor.runOne();
        assertThat(executor.waiting()).isZero();
        assertThat(checked).hasSize(2);
    }

    @Test
    void aRequestAtOnceIsNotHeldToTenSecondsButToTwoWithOneTrailing() {
        checks.ask(ONE);
        checks.askAtOnce(ONE);
        assertThat(checked).hasSize(2);
        for (int i = 0; i < 19; i++) {
            advanceMillis(100);
            checks.askAtOnce(ONE);
        }
        assertThat(checked).hasSize(2);
        advanceMillis(100);
        assertThat(checked).hasSize(3);
        advance(30);
        assertThat(checked).hasSize(3);
    }

    @Test
    void aCheckAtOnceDoesNotTakeThePlaceOfOneThatIsDueLater() {
        checks.ask(ONE);
        advance(3);
        checks.ask(ONE);
        checks.askAtOnce(ONE);
        assertThat(checked).hasSize(2);
        advanceMillis(6999);
        assertThat(checked).hasSize(2);
        advanceMillis(1);
        assertThat(checked).hasSize(3);
    }

    @Test
    void theProbeJoinsTheCheckThatIsRunningAndStartsOneOtherwiseWhateverTheSpacing() {
        executor.hold();
        CompletableFuture<String> first = checks.periodic(ONE);
        CompletableFuture<String> joined = checks.periodic(ONE);
        assertThat(joined).isSameAs(first);
        assertThat(executor.waiting()).isEqualTo(1);
        executor.release();
        assertThat(first).isCompletedWithValue("found");
        CompletableFuture<String> second = checks.periodic(ONE);
        assertThat(second).isNotSameAs(first).isCompletedWithValue("found");
        assertThat(checked).hasSize(2);
    }

    @Test
    void theProbeJoinsACheckThatARequestStarted() {
        executor.hold();
        checks.ask(ONE);
        CompletableFuture<String> probe = checks.periodic(ONE);
        assertThat(executor.waiting()).isEqualTo(1);
        assertThat(probe).isNotDone();
        executor.release();
        assertThat(probe).isCompletedWithValue("found");
    }

    @Test
    void theProbeCountsAsACheckForTheSpacing() {
        checks.periodic(ONE);
        checks.ask(ONE);
        assertThat(checked).hasSize(1);
        advance(10);
        assertThat(checked).hasSize(2);
    }

    @Test
    void theProbeChecksAPlayerThatIsNotTrackedYet() {
        tracked.clear();
        assertThat(checks.periodic(ONE)).isCompletedWithValue("found");
    }

    @Test
    void nothingIsAskedOfAPlayerThatIsNotTracked() {
        tracked.clear();
        checks.ask(ONE);
        checks.askAtOnce(ONE);
        checks.turned(ONE);
        checks.appeared(ONE);
        advance(600);
        assertThat(checked).isEmpty();
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aForgottenPlayerHasItsTimersCancelled() {
        checks.appeared(ONE);
        advance(1);
        checks.ask(ONE);
        checks.askAtOnce(ONE);
        checks.askAtOnce(ONE);
        assertThat(scheduler.pendingTasks()).isEqualTo(3);
        checks.forgotten(ONE);
        checks.forgotten(TWO);
        assertThat(scheduler.pendingTasks()).isZero();
        advance(600);
        assertThat(checked).hasSize(2);
    }

    @Test
    void aPlayerThatGoesBetweenARequestAndItsTrailingCheckIsNotChecked() {
        checks.ask(ONE);
        checks.ask(ONE);
        tracked.remove(ONE);
        advance(600);
        assertThat(checked).hasSize(1);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aCheckThatOutlivesItsForgottenPlayerLeavesTheNewOneAlone() {
        executor.hold();
        checks.ask(ONE);
        checks.forgotten(ONE);
        checks.ask(ONE);
        assertThat(executor.waiting()).isEqualTo(2);
        executor.runOne();
        checks.ask(ONE);
        // The new player's check is still the running one, so this request waits for it.
        assertThat(executor.waiting()).isEqualTo(1);
    }

    @Test
    void stoppingCancelsWhatIsWaitingAndNothingIsAskedAfter() {
        checks.appeared(ONE);
        advance(1);
        checks.ask(ONE);
        checks.askAtOnce(ONE);
        checks.askAtOnce(ONE);
        checks.stop();
        assertThat(scheduler.pendingTasks()).isZero();
        checks.ask(ONE);
        checks.askAtOnce(ONE);
        checks.appeared(TWO);
        checks.turned(ONE);
        assertThat(checks.periodic(ONE)).isCompletedWithValue(null);
        advance(600);
        assertThat(checked).hasSize(2);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aCheckAlreadyHandedToTheExecutorWhenStoppedIsNotMade() {
        executor.hold();
        CompletableFuture<String> probe = checks.periodic(ONE);
        checks.ask(ONE);
        checks.stop();
        executor.release();
        assertThat(checked).isEmpty();
        assertThat(probe).isCompletedWithValue(null);
        assertThat(executor.waiting()).isZero();
    }

    @Test
    void aRejectedCheckIsDroppedWithoutThrowingAndTheNextOneRuns() {
        executor.refuse(true);
        checks.ask(ONE);
        checks.askAtOnce(TWO);
        assertThat(checks.periodic(ONE)).isCompletedWithValue(null);
        executor.refuse(false);
        advance(10);
        checks.ask(ONE);
        assertThat(checked).containsExactly(ONE);
    }

    @Test
    void aRejectedTimerDoesNotThrowAndALaterRequestStillRuns() {
        boolean[] refuse = {false};
        Scheduler refusing = new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                if (refuse[0]) {
                    throw new java.util.concurrent.RejectedExecutionException("shut down");
                }
                return scheduler.schedule(task, delay);
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                return scheduler.scheduleAtFixedRate(task, initialDelay, period);
            }
        };
        SpeakerChecks<String> other = new SpeakerChecks<>(clock.ticker(), refusing, executor, tracked::contains,
            (player, started) -> {
                checked.add(player);
                return "found";
            });
        refuse[0] = true;
        other.appeared(ONE);
        other.ask(ONE);
        advance(10);
        other.ask(ONE);
        assertThat(checked).hasSize(2);
    }

    @Test
    void aCheckThatThrowsFindsNothingAndTheNextOneStillRuns() {
        check = player -> {
            throw new IllegalStateException("broken");
        };
        assertThat(checks.periodic(ONE)).isCompletedWithValue(null);
        check = player -> "found";
        assertThat(checks.periodic(ONE)).isCompletedWithValue("found");
    }

    @Test
    void aQuickTimerWhoseCheckIsRefusedDoesNotStopTheLaterOnes() {
        checks.appeared(ONE);
        executor.refuse(true);
        advance(10);
        executor.refuse(false);
        advance(10);
        assertThat(checked).hasSize(2);
    }

    @Test
    void aTrailingCheckThatIsRefusedDoesNotStopTheLaterOnes() {
        checks.ask(ONE);
        checks.ask(ONE);
        executor.refuse(true);
        advance(10);
        executor.refuse(false);
        checks.ask(ONE);
        advance(10);
        assertThat(checked).hasSize(2);
    }

    @Test
    void anErrorWhileACheckIsHandedOverIsThrownOnAndLeavesNoCheckRunning() {
        executor.fail(new LinkageError("broken"));
        assertThatThrownBy(() -> checks.periodic(ONE)).isInstanceOf(LinkageError.class);
        executor.fail(null);
        assertThat(checks.periodic(ONE)).isCompletedWithValue("found");
    }

    @Test
    void anErrorThrownByACheckIsThrownOnAndLeavesNoCheckRunning() {
        check = player -> {
            throw new LinkageError("broken");
        };
        assertThatThrownBy(() -> checks.periodic(ONE)).isInstanceOf(LinkageError.class);
        check = player -> "found";
        assertThat(checks.periodic(ONE)).isCompletedWithValue("found");
    }

    @Test
    void aPlayerThatTurnsOrAppearsAfterStopSetsNoTimer() {
        checks.stop();
        checks.turned(ONE);
        checks.appeared(TWO);
        assertThat(scheduler.pendingTasks()).isZero();
        assertThat(checked).isEmpty();
    }

    @Test
    void theProbeAfterStopChecksNothing() {
        executor.hold();
        checks.stop();
        assertThat(checks.periodic(ONE)).isCompletedWithValue(null);
        assertThat(executor.waiting()).isZero();
        assertThat(checked).isEmpty();
    }

    @Test
    void aCheckThatEndsAfterStopStartsNoOther() {
        executor.hold();
        checks.ask(ONE);
        checks.askAtOnce(ONE);
        checks.stop();
        executor.runOne();
        assertThat(executor.waiting()).isZero();
    }

    @Test
    void repeatedRequestsAtOnceSetOneTimer() {
        checks.askAtOnce(ONE);
        checks.askAtOnce(ONE);
        checks.askAtOnce(ONE);
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
    }

    @Test
    void aRequestAskedAgainAfterACheckAtOnceKeepsItsFirstDueTime() {
        checks.ask(ONE);
        checks.ask(ONE);
        advance(5);
        checks.askAtOnce(ONE);
        checks.ask(ONE);
        advance(5);
        assertThat(checked).hasSize(3);
    }

    @Test
    void aTimerThatHasFiredCanBeSetAgain() {
        checks.askAtOnce(ONE);
        checks.askAtOnce(ONE);
        advance(2);
        checks.askAtOnce(ONE);
        advance(2);
        assertThat(checked).hasSize(3);
        advance(10);
        checks.ask(ONE);
        checks.ask(ONE);
        advance(10);
        checks.ask(ONE);
        advance(10);
        assertThat(checked).hasSize(6);
    }

    @Test
    void aPlayerNoLongerTrackedLeavesNoTimerBehind() {
        checks.appeared(ONE);
        checks.askAtOnce(ONE);
        checks.askAtOnce(ONE);
        tracked.remove(ONE);
        advance(2);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aCheckThatEndsForAForgottenPlayerFreesNoLaterOne() {
        executor.hold();
        checks.ask(ONE);
        checks.forgotten(ONE);
        executor.runOne();
        checks.ask(ONE);
        checks.forgotten(ONE);
        CompletableFuture<String> later = checks.periodic(ONE);
        executor.runOne();
        assertThat(checks.periodic(ONE)).isSameAs(later);
        assertThat(executor.waiting()).isEqualTo(1);
    }

    /** A timer whose cancellation came too late to stop it. */
    private Scheduler uncancellable() {
        return new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                scheduler.schedule(task, delay);
                return () -> { };
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                return scheduler.scheduleAtFixedRate(task, initialDelay, period);
            }
        };
    }

    @Test
    void timersOfAForgottenPlayerThatFireAnywayDoNothing() {
        SpeakerChecks<String> late = new SpeakerChecks<>(clock.ticker(), uncancellable(), executor,
            tracked::contains, (player, started) -> {
                checked.add(player);
                return "found";
            });
        late.appeared(ONE);
        late.askAtOnce(ONE);
        late.askAtOnce(ONE);
        late.forgotten(ONE);
        advance(10);
        assertThat(checked).hasSize(2);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aQuickTimerThatFiresAfterStopDoesNothing() {
        SpeakerChecks<String> late = new SpeakerChecks<>(clock.ticker(), uncancellable(), executor,
            tracked::contains, (player, started) -> {
                checked.add(player);
                return "found";
            });
        late.appeared(ONE);
        late.stop();
        advance(10);
        assertThat(checked).hasSize(1);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    /** A timer that fires a millisecond before its time by the ticker the spacing is measured on. */
    private SpeakerChecks<String> firingEarly() {
        Scheduler early = new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                // Not the millisecond that is left over, or it would fire again and again without the time moving.
                Duration millisecond = Duration.ofMillis(1);
                return scheduler.schedule(task, delay.compareTo(millisecond) > 0 ? delay.minus(millisecond) : delay);
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                return scheduler.scheduleAtFixedRate(task, initialDelay, period);
            }
        };
        return new SpeakerChecks<>(clock.ticker(), early, executor, tracked::contains, (player, started) -> {
            checked.add(player);
            return "found";
        });
    }

    @Test
    void aTrailingTimerThatFiresEarlyIsSetAgain() {
        SpeakerChecks<String> early = firingEarly();
        early.ask(ONE);
        early.ask(ONE);
        advanceMillis(9999);
        assertThat(checked).hasSize(1);
        advanceMillis(1);
        assertThat(checked).hasSize(2);
    }

    @Test
    void aTimerForACheckAtOnceThatFiresEarlyIsSetAgain() {
        SpeakerChecks<String> early = firingEarly();
        early.askAtOnce(ONE);
        early.askAtOnce(ONE);
        advanceMillis(1999);
        assertThat(checked).hasSize(1);
        advanceMillis(1);
        assertThat(checked).hasSize(2);
    }
}
