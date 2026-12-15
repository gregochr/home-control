package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;

/** The order in which {@code OutcomeStore.await} schedules its deadline and registers its waiter. */
class OutcomeStoreAwaitOrderTest {

    private static final ResourceId LOUNGE = new ResourceId(ResourceKey.of("hue"), ResourceKind.of("rooms"),
        ResourceKey.of("lounge"));
    /** Handed to the store and moved past on a manual scheduler: virtual time, not patience. */
    private static final Duration WAIT = Duration.ofSeconds(10);

    private final ManualScheduler scheduler = new ManualScheduler();

    private static CommandId id(long n) {
        return new CommandId(new UUID(0, n));
    }

    private QueuedCommand command(long n) {
        return new QueuedCommand(TestSpecs.plain("cmd" + n), id(n), LOUNGE, scheduler.clock().instant(), "c");
    }

    private CommandStatus finalStatus(long n, Outcome outcome, Instant at) {
        return new CommandStatus(id(n), "cmd" + n, CommandStatus.Phase.FINAL, outcome, "c", at, null, at);
    }

    @Test
    void anAwaitWhoseDeadlineCannotBeScheduledLeavesNoWaiterRegistered() {
        Scheduler refusing = new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                throw new RejectedExecutionException("shutting down");
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                throw new RejectedExecutionException("shutting down");
            }
        };
        AtomicInteger lookups = new AtomicInteger();
        OutcomeStore refused = new OutcomeStore(Ticker.forClock(scheduler.clock()), refusing, id -> {
            lookups.incrementAndGet();
            return Optional.empty();
        });

        assertThatThrownBy(() -> refused.await(id(1), WAIT)).isInstanceOf(RejectedExecutionException.class);
        refused.wake();

        // A waiter left registered would have been evaluated by the wake, which looks the command up.
        assertThat(lookups).hasValue(0);
    }

    /**
     * A regression guard, not a fails-before test: a wake that lands between the steps of an await cannot leave a
     * timer behind on either ordering, because the await's own evaluation cancels it.
     */
    @Test
    void aWakeThatRacesTheAwaitLeavesNoTimerBehind() {
        AtomicReference<OutcomeStore> racing = new AtomicReference<>();
        Scheduler waking = new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                ScheduledHandle handle = scheduler.schedule(task, delay);
                // Another thread's wake lands while the await is between its steps.
                racing.get().wake();
                return handle;
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                return scheduler.scheduleAtFixedRate(task, initialDelay, period);
            }
        };
        OutcomeStore raced = new OutcomeStore(Ticker.forClock(scheduler.clock()), waking, id -> Optional.empty());
        racing.set(raced);
        Instant recordedAt = scheduler.clock().instant();
        raced.record(command(1), new Outcome.Succeeded(false, null), null, recordedAt);

        CompletableFuture<CommandStatus> future = raced.await(id(1), WAIT);

        assertThat(future).isCompleted();
        assertThat(Bounded.result(future)).isEqualTo(finalStatus(1, new Outcome.Succeeded(false, null), recordedAt));
        assertThat(scheduler.pendingTasks()).isZero();
        scheduler.advance(WAIT.plusSeconds(1));
        assertThat(Bounded.result(future)).isEqualTo(finalStatus(1, new Outcome.Succeeded(false, null), recordedAt));
    }
}
