package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;

class OutcomeStoreTest {

    private static final ResourceId LOUNGE = new ResourceId(ResourceKey.of("hue"), ResourceKind.of("rooms"),
        ResourceKey.of("lounge"));
    private static final Duration WAIT = Duration.ofSeconds(10);

    private final ManualScheduler scheduler = new ManualScheduler();
    private final Map<Long, Instant> at = new HashMap<>();
    private final Map<CommandId, CommandStatus> live = new HashMap<>();
    private Function<CommandId, Optional<CommandStatus>> lookup = id -> Optional.ofNullable(live.get(id));
    private final OutcomeStore store = new OutcomeStore(Ticker.forClock(scheduler.clock()), scheduler,
        id -> lookup.apply(id));

    private static CommandId id(long n) {
        return new CommandId(new UUID(0, n));
    }

    private QueuedCommand command(long n) {
        return new QueuedCommand(TestSpecs.plain("cmd" + n), id(n), LOUNGE, scheduler.clock().instant(), "c");
    }

    private void record(long n, Outcome outcome) {
        Instant now = scheduler.clock().instant();
        at.put(n, now);
        store.record(command(n), outcome, null, now);
    }

    private void running(long n) {
        live.put(id(n), new CommandStatus(id(n), "cmd" + n, CommandStatus.Phase.RUNNING, null));
    }

    private void queued(long n) {
        live.put(id(n), new CommandStatus(id(n), "cmd" + n, CommandStatus.Phase.QUEUED, null));
    }

    /** What a waiter or a lookup sees: the original's caller and enqueue time, the shown command's end time. */
    private CommandStatus finalStatus(long original, long endedBy, Outcome outcome) {
        return new CommandStatus(id(original), "cmd" + original, CommandStatus.Phase.FINAL, outcome, "c",
            at.get(original), null, at.get(endedBy));
    }

    @Test
    void aRecordedOutcomeCanBeFound() {
        record(1, new Outcome.Succeeded(false, null));

        assertThat(store.find(id(1))).contains(finalStatus(1, 1, new Outcome.Succeeded(false, null)));
        assertThat(store.find(id(2))).isEmpty();
    }

    @Test
    void anOutcomeLivesExactlyTenMinutes() {
        record(1, new Outcome.DroppedStale());

        scheduler.advance(Duration.ofMinutes(10).minusMillis(1));
        assertThat(store.find(id(1))).isPresent();

        scheduler.advance(Duration.ofMillis(1));
        assertThat(store.find(id(1))).isEmpty();
    }

    @Test
    void aThousandOutcomesAreKeptAndTheThousandAndFirstEvictsTheOldest() {
        for (int i = 1; i <= OutcomeStore.CAPACITY; i++) {
            record(i, new Outcome.DroppedStale());
        }
        assertThat(store.find(id(1))).isPresent();
        assertThat(store.find(id(OutcomeStore.CAPACITY))).isPresent();

        record(OutcomeStore.CAPACITY + 1, new Outcome.DroppedStale());

        assertThat(store.find(id(1))).isEmpty();
        assertThat(store.find(id(2))).isPresent();
        assertThat(store.find(id(OutcomeStore.CAPACITY + 1))).isPresent();
    }

    @Test
    void theConstantsAreTenMinutesAndAThousand() {
        assertThat(OutcomeStore.TTL).isEqualTo(Duration.ofMinutes(10));
        assertThat(OutcomeStore.CAPACITY).isEqualTo(1000);
    }

    // Path compression

    @Test
    void aChainLongerThanSixteenIsCompressedToOneHop() {
        int length = 20;
        for (int i = 1; i < length; i++) {
            record(i, new Outcome.Merged(id(i + 1)));
        }
        for (int i = 1; i < length; i++) {
            assertThat(store.find(id(i)).orElseThrow().outcome()).isEqualTo(new Outcome.Merged(id(length)));
        }
        record(length, new Outcome.Succeeded(false, null));
        assertThat(store.find(id(1)).orElseThrow().outcome()).isEqualTo(new Outcome.Merged(id(length)));
    }

    @Test
    void supersededLinksAreCompressedToo() {
        record(1, new Outcome.Merged(id(2)));
        record(2, new Outcome.Superseded(id(3)));

        assertThat(store.find(id(1)).orElseThrow().outcome()).isEqualTo(new Outcome.Merged(id(3)));
        assertThat(store.find(id(2)).orElseThrow().outcome()).isEqualTo(new Outcome.Superseded(id(3)));
    }

    @Test
    void evictingOneOfSeveralPointersKeepsTheOthersCompressible() {
        record(1, new Outcome.Merged(id(100)));
        record(2, new Outcome.Merged(id(100)));
        for (int i = 3; i < OutcomeStore.CAPACITY + 1; i++) {
            record(i, new Outcome.DroppedStale());
        }
        assertThat(store.find(id(1))).isPresent();
        record(5000, new Outcome.DroppedStale());
        assertThat(store.find(id(1))).isEmpty();
        assertThat(store.find(id(2))).isPresent();

        record(100, new Outcome.Superseded(id(200)));

        assertThat(store.find(id(2)).orElseThrow().outcome()).isEqualTo(new Outcome.Merged(id(200)));
    }

    @Test
    void evictingTheOnlyPointerAndThenRecordingTheSurvivorIsHarmless() {
        record(1, new Outcome.Merged(id(100)));
        for (int i = 2; i <= OutcomeStore.CAPACITY; i++) {
            record(i, new Outcome.DroppedStale());
        }
        record(5000, new Outcome.DroppedStale());
        assertThat(store.find(id(1))).isEmpty();

        record(100, new Outcome.Succeeded(false, null));

        assertThat(store.find(id(100))).isPresent();
    }

    // Await

    @Test
    void awaitCompletesAtOnceForEveryTerminalOutcome() {
        record(1, new Outcome.Succeeded(false, 7));
        record(2, new Outcome.Succeeded(true, null));
        record(3, new Outcome.Failed(Problems.internal()));
        record(4, new Outcome.DroppedStale());

        for (int n = 1; n <= 4; n++) {
            CompletableFuture<CommandStatus> future = store.await(id(n), WAIT);
            assertThat(future).isCompleted();
            assertThat(future.join()).isEqualTo(store.find(id(n)).orElseThrow());
        }
        assertThat(scheduler.pendingTasks()).isZero();
    }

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
        OutcomeStore raced = new OutcomeStore(Ticker.forClock(scheduler.clock()), waking, id -> lookup.apply(id));
        racing.set(raced);
        raced.record(command(1), new Outcome.Succeeded(false, null), null, scheduler.clock().instant());
        at.put(1L, scheduler.clock().instant());

        CompletableFuture<CommandStatus> future = raced.await(id(1), WAIT);

        assertThat(future).isCompleted();
        assertThat(future.join()).isEqualTo(finalStatus(1, 1, new Outcome.Succeeded(false, null)));
        assertThat(scheduler.pendingTasks()).isZero();
        scheduler.advance(WAIT.plusSeconds(1));
        assertThat(future.join()).isEqualTo(finalStatus(1, 1, new Outcome.Succeeded(false, null)));
    }

    @Test
    void awaitOnAQueuedCommandCompletesWhenItSucceeds() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);
        assertThat(future).isNotDone();

        live.remove(id(1));
        record(1, new Outcome.Succeeded(false, null));
        store.wake();

        assertThat(future.join()).isEqualTo(finalStatus(1, 1, new Outcome.Succeeded(false, null)));
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void awaitFollowsAMergeAndThenASupersessionToTheSurvivorsSuccess() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);
        live.remove(id(1));
        record(1, new Outcome.Merged(id(2)));
        queued(2);
        store.wake();
        assertThat(future).isNotDone();

        live.remove(id(2));
        record(2, new Outcome.Superseded(id(3)));
        running(3);
        store.wake();
        assertThat(future).isNotDone();

        scheduler.advance(Duration.ofSeconds(3));
        live.remove(id(3));
        record(3, new Outcome.Succeeded(false, 40));
        store.wake();

        assertThat(future).isCompleted();
        assertThat(future.join()).isEqualTo(finalStatus(1, 3, new Outcome.Succeeded(false, 40)));
        assertThat(future.join().commandId()).isEqualTo(id(1));
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void awaitFollowsAMergeToTheSurvivorsFailure() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);
        live.remove(id(1));
        record(1, new Outcome.Merged(id(2)));
        running(2);
        store.wake();
        assertThat(future).isNotDone();

        live.remove(id(2));
        record(2, new Outcome.Failed(Problems.internal()));
        store.wake();

        assertThat(future.join().outcome()).isEqualTo(new Outcome.Failed(Problems.internal()));
    }

    @Test
    void awaitFollowsAMergeToTheSurvivorGoingStale() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);
        live.remove(id(1));
        record(1, new Outcome.Merged(id(2)));
        queued(2);
        live.remove(id(2));
        record(2, new Outcome.DroppedStale());
        store.wake();

        assertThat(future.join().outcome()).isEqualTo(new Outcome.DroppedStale());
    }

    @Test
    void theOriginalDeadlineIsKeptAcrossAReplacementAndCompletesWithTheLatestStatus() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), Duration.ofSeconds(5));
        scheduler.advance(Duration.ofSeconds(4));
        live.remove(id(1));
        record(1, new Outcome.Merged(id(2)));
        running(2);
        store.wake();
        assertThat(future).isNotDone();

        scheduler.advance(Duration.ofMillis(999));
        assertThat(future).isNotDone();
        scheduler.advance(Duration.ofMillis(1));

        assertThat(future).isCompleted();
        CommandStatus status = future.join();
        assertThat(status.commandId()).isEqualTo(id(1));
        assertThat(status.phase()).isEqualTo(CommandStatus.Phase.RUNNING);
        assertThat(status.outcome()).isNull();
    }

    @Test
    void theDeadlineCompletesAStillQueuedCommandWithItsLatestStatus() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);

        scheduler.advance(WAIT);

        assertThat(future.join()).isEqualTo(new CommandStatus(id(1), "cmd1", CommandStatus.Phase.QUEUED, null));
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void theDeadlineShowsTheRunningSurvivorsStartUnderTheOriginalsCallerAndEnqueueTime() {
        Instant enqueued = scheduler.clock().instant();
        Instant started = enqueued.plusSeconds(1);
        live.put(id(2), new CommandStatus(id(2), "cmd2", CommandStatus.Phase.RUNNING, null, "other",
            enqueued.plusMillis(5), started, null));
        record(1, new Outcome.Merged(id(2)));
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);

        scheduler.advance(WAIT);

        assertThat(future.join()).isEqualTo(new CommandStatus(id(1), "cmd1", CommandStatus.Phase.RUNNING, null, "c",
            enqueued, started, null));
    }

    @Test
    void aSurvivorThatHasExpiredLeavesTheOriginalQueuedWithItsCallerAndEnqueueTime() {
        Instant enqueued = scheduler.clock().instant();
        record(1, new Outcome.Merged(id(2)));
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);

        scheduler.advance(WAIT);

        assertThat(future.join()).isEqualTo(new CommandStatus(id(1), "cmd1", CommandStatus.Phase.QUEUED, null, "c",
            enqueued, null, null));
    }

    @Test
    void anEntryKeepsTheCallerTheTimesAndTheAcceptanceSequence() {
        Instant enqueued = scheduler.clock().instant();
        QueuedCommand accepted = command(1).accepted(7, 0L);
        store.record(accepted, new Outcome.Succeeded(false, null), enqueued.plusSeconds(1), enqueued.plusSeconds(2));

        assertThat(store.find(id(1))).contains(new CommandStatus(id(1), "cmd1", CommandStatus.Phase.FINAL,
            new Outcome.Succeeded(false, null), "c", enqueued, enqueued.plusSeconds(1), enqueued.plusSeconds(2)));
        assertThat(store.sequenceOf(id(1))).contains(7L);
        assertThat(store.sequenceOf(id(2))).isEmpty();
    }

    @Test
    void aSequenceExpiresWithItsEntryAndSurvivesRedirection() {
        store.record(command(1).accepted(3, 0L), new Outcome.Merged(id(2)), null, scheduler.clock().instant());
        store.record(command(2).accepted(4, 0L), new Outcome.Superseded(id(3)), null, scheduler.clock().instant());

        assertThat(store.sequenceOf(id(1))).contains(3L);
        assertThat(store.find(id(1)).orElseThrow().outcome()).isEqualTo(new Outcome.Merged(id(3)));

        scheduler.advance(OutcomeStore.TTL);

        assertThat(store.sequenceOf(id(1))).isEmpty();
    }

    @Test
    void aCancelOutPairIsTerminalAtOnceWithNoop() {
        record(1, new Outcome.Succeeded(true, null));
        record(2, new Outcome.Succeeded(true, null));

        assertThat(store.await(id(1), WAIT).join().outcome()).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(store.await(id(2), WAIT).join().outcome()).isEqualTo(new Outcome.Succeeded(true, null));
    }

    @Test
    void anOutcomeRecordedBetweenRegisteringAndCheckingIsNotLost() {
        lookup = id -> {
            record(1, new Outcome.Succeeded(false, null));
            return Optional.empty();
        };

        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);

        assertThat(future.join().outcome()).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void awaitOnAnUnknownCommandIsRejectedAsNotFound() {
        CompletableFuture<CommandStatus> future = store.await(id(9), WAIT);

        assertThat(future).isCompletedExceptionally();
        assertThat(future).failsWithin(Duration.ofSeconds(1)).withThrowableOfType(ExecutionException.class)
            .havingCause().isInstanceOf(CommandRejectedException.class)
            .satisfies(cause -> assertThat(((CommandRejectedException) cause).problem().type())
                .isEqualTo(ProblemType.NOT_FOUND));
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aCommandThatDisappearsBeforeTheDeadlineIsRejectedAsNotFound() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);
        live.remove(id(1));

        scheduler.advance(WAIT);

        assertThat(future).isCompletedExceptionally();
    }

    @Test
    void aSurvivorThatHasExpiredLeavesTheWaiterWithANonFinalStatusAtTheDeadline() {
        record(1, new Outcome.Merged(id(2)));
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);
        assertThat(future).isNotDone();

        scheduler.advance(WAIT);

        CommandStatus status = future.join();
        assertThat(status.commandId()).isEqualTo(id(1));
        assertThat(status.phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(status.outcome()).isNull();
    }

    @Test
    void aDeadlineThatFiresBeforeTheWaiterIsRegisteredStillCompletes() {
        queued(1);
        Scheduler runsAtOnce = new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                task.run();
                return () -> { };
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                throw new UnsupportedOperationException();
            }
        };
        OutcomeStore immediate = new OutcomeStore(Ticker.forClock(scheduler.clock()), runsAtOnce,
            id -> Optional.ofNullable(live.get(id)));

        CompletableFuture<CommandStatus> future = immediate.await(id(1), Duration.ZERO);

        assertThat(future.join().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void wakingWithNoWaitersIsHarmless() {
        store.wake();

        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aWakeUpThatArrivesWhileTheFirstCheckIsInProgressIsNotLost() {
        boolean[] first = {true};
        lookup = id -> {
            if (first[0]) {
                first[0] = false;
                record(1, new Outcome.Succeeded(false, null));
                store.wake();
                return Optional.of(new CommandStatus(id(1), "cmd1", CommandStatus.Phase.QUEUED, null));
            }
            return Optional.empty();
        };

        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);

        assertThat(future).isCompleted();
        assertThat(future.join().outcome()).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aWaiterWhoseFutureIsAlreadyDoneIsDroppedAtTheNextWake() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
        future.cancel(true);

        store.wake();

        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aWaiterIsCompletedByWakeAloneWhenTheOutcomeIsRecordedLater() {
        queued(1);
        CompletableFuture<CommandStatus> future = store.await(id(1), WAIT);
        live.remove(id(1));
        record(1, new Outcome.DroppedStale());
        assertThat(future).isNotDone();

        store.wake();

        assertThat(future).isCompleted();
    }
}
