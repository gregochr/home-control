package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/**
 * Timers that do not behave as asked: one that fires although it was cancelled does nothing, and one that fires a
 * little before its time is set again.
 */
class SpeakerTimersTest {

    private static final PlayerId ONE = FakeIds.player(1);

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final List<PlayerId> checked = new ArrayList<>();

    private SpeakerChecks<String> on(Scheduler timers) {
        return new SpeakerChecks<>(clock.ticker(), timers, Runnable::run, player -> true, player -> null,
            (player, mark) -> {
                checked.add(player);
                return "found";
            });
    }

    private void advance(long seconds) {
        scheduler.advance(Duration.ofSeconds(seconds));
    }

    private void advanceMillis(long millis) {
        scheduler.advance(Duration.ofMillis(millis));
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
        SpeakerChecks<String> late = on(uncancellable());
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
        SpeakerChecks<String> late = on(uncancellable());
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
        return on(early);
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
