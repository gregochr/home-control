package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** How often a player's return is let read it (ADR-0043). */
class ReturnReadsTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final Duration SECOND = Duration.ofSeconds(1);

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final List<PlayerId> read = new ArrayList<>();
    private boolean usable = true;
    /** What the timer handed over is run at once, unless a test has it held back or turned away. */
    private Executor handOver = Runnable::run;
    private boolean noTimer;
    private boolean readsTurnedAway;
    private final ReturnReads returns = new ReturnReads(clock.ticker(), new Timer(), task -> handOver.execute(task),
        player -> usable, this::reads);

    private void reads(PlayerId player) {
        if (readsTurnedAway) {
            throw new RejectedExecutionException("full");
        }
        read.add(player);
    }

    private final class Timer implements Scheduler {

        @Override
        public ScheduledHandle schedule(Runnable task, Duration delay) {
            if (noTimer) {
                throw new RejectedExecutionException("no timer");
            }
            return scheduler.schedule(task, delay);
        }

        @Override
        public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
            return scheduler.scheduleAtFixedRate(task, initialDelay, period);
        }
    }

    private void pass(int seconds) {
        for (int second = 0; second < seconds; second++) {
            scheduler.advance(SECOND);
        }
    }

    @Test
    void theFirstReturnIsReadAtOnceAndEachPlayerHasItsOwnTime() {
        returns.returned(ONE);
        returns.returned(TWO);

        assertThat(read).containsExactly(ONE, TWO);
    }

    @Test
    void returnsWithinTenSecondsBecomeOneReadWhenTheyAreOver() {
        returns.returned(ONE);
        pass(2);
        returns.returned(ONE);
        returns.returned(ONE);
        pass(7);
        assertThat(read).containsExactly(ONE);

        pass(1);

        assertThat(read).containsExactly(ONE, ONE);
        pass(60);
        assertThat(read).hasSize(2);
    }

    @Test
    void theReadThatWaitedStartsTheNextTenSeconds() {
        returns.returned(ONE);
        returns.returned(ONE);
        pass(10);
        returns.returned(ONE);
        pass(9);
        assertThat(read).hasSize(2);

        pass(1);

        assertThat(read).hasSize(3);
    }

    @Test
    void aReturnAfterTenQuietSecondsIsReadAtOnce() {
        returns.returned(ONE);
        pass(10);

        returns.returned(ONE);

        assertThat(read).hasSize(2);
    }

    @Test
    void aPlayerGoneAgainWhenItsTimeIsOverIsNotReadAndItsNextReturnIsReadAtOnce() {
        returns.returned(ONE);
        returns.returned(ONE);
        usable = false;
        pass(11);
        assertThat(read).hasSize(1);
        usable = true;

        returns.returned(ONE);

        assertThat(read).hasSize(2);
    }

    @Test
    void aForgottenPlayersWaitingReadIsDroppedAndItStartsAfresh() {
        returns.returned(ONE);
        returns.returned(ONE);
        returns.retain(Set.of(TWO));

        returns.returned(ONE);

        assertThat(read).hasSize(2);
        pass(30);
        assertThat(read).hasSize(2);
    }

    @Test
    void aPlayerStillNamedKeepsItsTime() {
        returns.returned(ONE);
        returns.retain(Set.of(ONE, TWO));

        returns.returned(ONE);

        assertThat(read).hasSize(1);
    }

    @Test
    void aWaitingReadThatIsTurnedAwayDoesNotStopLaterReturnsBeingRead() {
        returns.returned(ONE);
        returns.returned(ONE);
        handOver = task -> {
            throw new RejectedExecutionException("full");
        };
        pass(11);
        assertThat(read).hasSize(1);
        handOver = Runnable::run;

        returns.returned(ONE);

        assertThat(read).hasSize(2);
    }

    @Test
    void aWaitingReadThatRunsAfterAReturnHasReadAlreadyMakesNoSecondRead() {
        List<Runnable> late = new ArrayList<>();
        handOver = late::add;
        returns.returned(ONE);
        returns.returned(ONE);
        pass(11);

        returns.returned(ONE);
        assertThat(read).hasSize(2);
        late.forEach(Runnable::run);

        assertThat(read).hasSize(2);
    }

    /** The caller is the listeners' thread, with more to do. */
    @Test
    void aTimerThatTakesNothingIsNotThrownToWhoeverReturnedAndIsAskedAgain() {
        returns.returned(ONE);
        noTimer = true;

        assertThat(returns.returned(ONE)).isFalse();
        noTimer = false;
        assertThat(returns.returned(ONE)).isTrue();
        pass(10);

        assertThat(read).hasSize(2);
    }

    @Test
    void aReadTurnedAwayAtOnceIsSaidSoAndTheNextReturnIsReadAtOnce() {
        readsTurnedAway = true;
        assertThat(returns.returned(ONE)).isFalse();
        readsTurnedAway = false;

        assertThat(returns.returned(ONE)).isTrue();

        assertThat(read).containsExactly(ONE);
    }

    @Test
    void aReturnSaysItsReadIsMadeOrWaiting() {
        assertThat(returns.returned(ONE)).isTrue();
        assertThat(returns.returned(ONE)).isTrue();
        assertThat(returns.returned(ONE)).isTrue();
        returns.stop();

        assertThat(returns.returned(ONE)).isFalse();
    }

    /** What is on its way is not asked for again by anyone else (ADR-0045). */
    @Test
    void aReadIsWaitingFromTheReturnThatPutItOffUntilItIsMade() {
        returns.returned(ONE);
        assertThat(returns.waiting(ONE)).isFalse();
        returns.returned(ONE);
        assertThat(returns.waiting(ONE)).isTrue();
        assertThat(returns.waiting(TWO)).isFalse();

        pass(10);

        assertThat(returns.waiting(ONE)).isFalse();
    }

    @Test
    void aWaitingReadThatIsTurnedAwayIsNoLongerOnItsWay() {
        returns.returned(ONE);
        returns.returned(ONE);
        handOver = task -> {
            throw new RejectedExecutionException("full");
        };

        pass(10);

        assertThat(returns.waiting(ONE)).isFalse();
    }

    @Test
    void nothingIsOnItsWayAfterAStop() {
        returns.returned(ONE);
        returns.returned(ONE);

        returns.stop();

        assertThat(returns.waiting(ONE)).isFalse();
    }

    @Test
    void nothingIsReadAfterAStop() {
        returns.returned(ONE);
        returns.returned(ONE);

        returns.stop();
        pass(30);
        returns.returned(TWO);

        assertThat(read).containsExactly(ONE);
    }
}
