package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/**
 * Hue's all-off lives on {@code bridge/home} and sweeps the lighting commands queued on every room. The queues are
 * separate, so the sweep goes by the household-wide acceptance sequence.
 */
class SupersedeTest {

    private static final CommandFamily LIGHTING = CommandFamily.of(TestSpecs.LIGHTING);

    private final QueueHarness h = new QueueHarness("lounge", "kitchen", "home");

    private Sweep sweep(String room, CommandId into) {
        return h.queues.supersedeQueued(QueueHarness.room(room), LIGHTING, into);
    }

    private long sequence(String room, CommandId id) {
        return h.queues.queueFor(QueueHarness.room(room)).orElseThrow().sequenceOf(id).orElseThrow();
    }

    private static Outcome.Executed ok() {
        return new Outcome.Succeeded(false, null);
    }

    private static FakeCommandSpec lighting(String name) {
        return FakeCommandSpec.named(name).family(TestSpecs.LIGHTING).build();
    }

    // What is removed

    @Test
    void queuedCommandsOfTheFamilyAcceptedBeforeIntoAreSupersededAndAllOthersKept() {
        RecordingSubscriber sink = new RecordingSubscriber();
        h.store.subscribe(null, sink);
        CommandId toggle = h.enqueue("lounge", TestSpecs.toggle());
        CommandId recall = h.enqueue("lounge", TestSpecs.recall());
        CommandId volumeUp = h.enqueue("lounge", TestSpecs.volumeUp(1));
        CommandId volume = h.enqueue("lounge", TestSpecs.setVolume(3));
        CommandId kitchen = h.enqueue("kitchen", TestSpecs.toggle());
        CommandId into = h.enqueue("home", TestSpecs.off());
        CommandId after = h.enqueue("lounge", TestSpecs.on());

        Sweep result = sweep("lounge", into);

        assertThat(result).isEqualTo(new Sweep(2, Optional.empty()));
        assertThat(h.outcome(toggle)).isEqualTo(new Outcome.Superseded(into));
        assertThat(h.outcome(recall)).isEqualTo(new Outcome.Superseded(into));
        for (CommandId kept : List.of(volumeUp, volume, after, kitchen, into)) {
            assertThat(h.queues.status(kept).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        }
        assertThat(h.state("lounge").pendingCommandId()).isEqualTo(after.toString());
        assertThat(h.desired("lounge", TestSpecs.LIGHTING)).isEqualTo("on");
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events().stream()
            .filter(event -> event.type() == EventType.COMMAND).map(event -> (CommandEventData) event.data()))
            .containsExactly(
                new CommandEventData(toggle.toString(), "toggle", CommandEventStatus.SUPERSEDED, into.toString(),
                    null, null).withCaller("test-client", h.clock.instant(), null, h.clock.instant()),
                new CommandEventData(recall.toString(), "recall", CommandEventStatus.SUPERSEDED, into.toString(),
                    null, null).withCaller("test-client", h.clock.instant(), null, h.clock.instant())));
    }

    @Test
    void theSweepRecomputesDesiredAndEmitsOneStateEvent() {
        h.enqueue("lounge", TestSpecs.toggle());
        h.enqueue("lounge", TestSpecs.recall());
        CommandId into = h.enqueue("home", TestSpecs.off());
        assertThat(h.desired("lounge", TestSpecs.LIGHTING)).isEqualTo("scene");
        long before = h.store.seq();

        sweep("lounge", into);

        assertThat(h.desired("lounge", TestSpecs.LIGHTING)).isNull();
        assertThat(h.state("lounge").pendingCommandId()).isNull();
        assertThat(h.store.seq()).isEqualTo(before + 3);
    }

    @Test
    void aCommandAcceptedAfterIntoAndBeforeTheSweepReachesItsQueueIsKeptAndRuns() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId into = h.enqueue("home", TestSpecs.off());
        CommandId newer = h.enqueue("lounge", TestSpecs.on());
        assertThat(sequence("lounge", newer)).isGreaterThan(sequence("home", into));

        Sweep result = sweep("lounge", into);

        assertThat(result.superseded()).isEqualTo(1);
        assertThat(h.outcome(older)).isEqualTo(new Outcome.Superseded(into));
        assertThat(h.runNext("lounge")).isTrue();
        assertThat(h.seen).extracting(QueueHarness.Seen::command).containsExactly("on");
        assertThat(h.outcome(newer)).isEqualTo(ok());
    }

    @Test
    void intoInTheSameQueueIsKeptBecauseOnlyLowerSequencesAreRemoved() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId into = h.enqueue("lounge", TestSpecs.recall());

        Sweep result = sweep("lounge", into);

        assertThat(result).isEqualTo(new Sweep(1, Optional.empty()));
        assertThat(h.outcome(older)).isEqualTo(new Outcome.Superseded(into));
        assertThat(h.queues.status(into).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void aMergedCommandTakesTheSequenceOfTheCommandThatMergedIntoIt() {
        CommandId first = h.enqueue("lounge", TestSpecs.light("brightness"));
        CommandId into = h.enqueue("home", TestSpecs.off());
        CommandId second = h.enqueue("lounge", TestSpecs.light("colour"));

        Sweep result = sweep("lounge", into);

        assertThat(result).isEqualTo(new Sweep(0, Optional.empty()));
        assertThat(h.outcome(first)).isEqualTo(new Outcome.Merged(second));
        assertThat(h.queues.status(second).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(sequence("lounge", second)).isGreaterThan(sequence("home", into));
    }

    @Test
    void anEmptyQueueSweepsNothing() {
        CommandId into = h.enqueue("home", TestSpecs.off());
        long before = h.store.seq();

        assertThat(sweep("kitchen", into)).isEqualTo(new Sweep(0, Optional.empty()));
        assertThat(h.store.seq()).isEqualTo(before);
    }

    // The running command

    private Sweep sweepWhileRunning(CommandId into, String room) {
        AtomicReference<Sweep> during = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            during.set(sweep(room, into));
            return ok();
        };
        h.runNext(room);
        return during.get();
    }

    @Test
    void aRunningCommandOfTheFamilyAcceptedBeforeIntoIsReturnedAndNotTouched() {
        CommandId running = h.enqueue("lounge", TestSpecs.toggle());
        CommandId queued = h.enqueue("lounge", TestSpecs.recall());
        CommandId into = h.enqueue("home", TestSpecs.off());

        Sweep result = sweepWhileRunning(into, "lounge");

        assertThat(result).isEqualTo(new Sweep(1, Optional.of(running)));
        assertThat(h.outcome(running)).isEqualTo(ok());
        assertThat(h.outcome(queued)).isEqualTo(new Outcome.Superseded(into));
    }

    @Test
    void aRunningCommandOfTheFamilyAcceptedAfterIntoIsNotReturned() {
        CommandId into = h.enqueue("home", TestSpecs.off());
        CommandId running = h.enqueue("lounge", TestSpecs.toggle());

        Sweep result = sweepWhileRunning(into, "lounge");

        assertThat(result).isEqualTo(new Sweep(0, Optional.empty()));
        assertThat(h.outcome(running)).isEqualTo(ok());
    }

    @Test
    void aRunningCommandOfAnotherFamilyIsNotReturnedEvenIfOlder() {
        h.enqueue("lounge", TestSpecs.group());
        CommandId into = h.enqueue("home", TestSpecs.off());

        assertThat(sweepWhileRunning(into, "lounge")).isEqualTo(new Sweep(0, Optional.empty()));
    }

    @Test
    void aRunningCommandWithNoFamilyIsNotReturned() {
        h.enqueue("lounge", TestSpecs.favourite());
        CommandId into = h.enqueue("home", TestSpecs.off());

        assertThat(sweepWhileRunning(into, "lounge")).isEqualTo(new Sweep(0, Optional.empty()));
    }

    // The running command, read alone

    private Optional<CommandId> runningBeforeWhileRunning(CommandId into, String room) {
        AtomicReference<Optional<CommandId>> during = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            during.set(h.queues.runningBefore(QueueHarness.room(room), LIGHTING, into));
            return ok();
        };
        h.runNext(room);
        return during.get();
    }

    @Test
    void runningBeforeNamesTheOlderRunningCommandAndRemovesNothing() {
        CommandId running = h.enqueue("lounge", TestSpecs.toggle());
        CommandId queued = h.enqueue("lounge", TestSpecs.recall());
        CommandId into = h.enqueue("home", TestSpecs.off());

        assertThat(runningBeforeWhileRunning(into, "lounge")).contains(running);
        assertThat(h.queues.status(queued).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void runningBeforeIgnoresACommandAcceptedAfterIntoOfAnotherFamilyOrOfNone() {
        CommandId into = h.enqueue("home", TestSpecs.off());
        h.enqueue("lounge", TestSpecs.toggle());
        assertThat(runningBeforeWhileRunning(into, "lounge")).isEmpty();

        CommandId otherInto = h.enqueue("home", TestSpecs.off());
        h.enqueue("kitchen", TestSpecs.group());
        assertThat(runningBeforeWhileRunning(otherInto, "kitchen")).isEmpty();
    }

    @Test
    void runningBeforeOfAnIdleQueueIsEmpty() {
        CommandId into = h.enqueue("home", TestSpecs.off());

        assertThat(h.queues.runningBefore(QueueHarness.room("lounge"), LIGHTING, into)).isEmpty();
    }

    @Test
    void runningBeforeValidatesItsParts() {
        CommandId into = h.enqueue("home", TestSpecs.off());
        CommandId unknown = new CommandId(new UUID(9, 9));

        assertThatIllegalArgumentException().isThrownBy(() -> h.queues.runningBefore(
            QueueHarness.room("nowhere"), LIGHTING, into)).withMessageContaining("hue:rooms/nowhere");
        assertThatIllegalArgumentException().isThrownBy(() -> h.queues.runningBefore(
            QueueHarness.room("lounge"), LIGHTING, unknown)).withMessageContaining(unknown.toString());
        assertThatNullPointerException().isThrownBy(() -> h.queues.runningBefore(
            QueueHarness.room("lounge"), null, into)).withMessage("family");
        assertThatNullPointerException().isThrownBy(() -> h.queues.runningBefore(
            QueueHarness.room("lounge"), LIGHTING, null)).withMessage("into");
    }

    // Finding into

    @Test
    void intoThatIsRunningInAnotherQueueIsFoundThereAndSweepsTheRoomsBeforeIt() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId into = h.enqueue("home", TestSpecs.off());
        AtomicReference<Sweep> during = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            during.set(sweep("lounge", into));
            return ok();
        };

        h.runNext("home");

        assertThat(during.get()).isEqualTo(new Sweep(1, Optional.empty()));
        assertThat(h.outcome(older)).isEqualTo(new Outcome.Superseded(into));
    }

    @Test
    void intoThatHasAlreadyFinishedIsFoundInTheOutcomeStoreWithItsSequence() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId into = h.enqueue("home", TestSpecs.off());
        CommandId newer = h.enqueue("lounge", TestSpecs.on());
        h.runNext("home");
        assertThat(h.outcome(into)).isEqualTo(ok());

        Sweep result = sweep("lounge", into);

        assertThat(result).isEqualTo(new Sweep(1, Optional.empty()));
        assertThat(h.outcome(older)).isEqualTo(new Outcome.Superseded(into));
        assertThat(h.queues.status(newer).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void anUnknownResourceOrAnUnknownIntoIsAnIllegalArgument() {
        CommandId into = h.enqueue("home", TestSpecs.off());
        CommandId unknown = new CommandId(new UUID(9, 9));
        ResourceId nowhere = QueueHarness.room("nowhere");

        assertThatIllegalArgumentException().isThrownBy(() -> h.queues.supersedeQueued(nowhere, LIGHTING, into))
            .withMessageContaining("hue:rooms/nowhere");
        assertThatIllegalArgumentException().isThrownBy(() -> sweep("lounge", unknown))
            .withMessageContaining(unknown.toString());
        assertThatNullPointerException().isThrownBy(() -> h.queues.supersedeQueued(
            QueueHarness.room("lounge"), null, into)).withMessage("family");
        assertThatNullPointerException().isThrownBy(() -> sweep("lounge", null)).withMessage("into");
    }

    @Test
    void aFinishedCommandWhoseOutcomeHasExpiredIsAnUnknownInto() {
        CommandId into = h.enqueue("home", TestSpecs.off());
        h.runNext("home");
        h.scheduler.advance(OutcomeStore.TTL);

        assertThatIllegalArgumentException().isThrownBy(() -> sweep("lounge", into));
    }

    // Waiting for a superseded command

    @Test
    void awaitOnASupersededCommandFollowsItToIntoInAnotherQueue() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId into = h.enqueue("home", TestSpecs.off());
        sweep("lounge", into);
        // Virtual time on a manual scheduler, handed to the store: not patience.
        CompletableFuture<CommandStatus> future = h.queues.outcomes().await(older, Duration.ofSeconds(10));
        assertThat(future).isNotDone();

        h.runNext("home");

        assertThat(future).isCompleted();
        CommandStatus status = Bounded.result(future);
        assertThat(status.commandId()).isEqualTo(older);
        assertThat(status.phase()).isEqualTo(CommandStatus.Phase.FINAL);
        assertThat(status.outcome()).isEqualTo(ok());
    }

    // Sequences

    @Test
    void theSequenceIsHouseholdWideAndMergedAndCancelledCommandsTakeOneToo() {
        CommandId first = h.enqueue("lounge", TestSpecs.toggle());
        CommandId second = h.enqueue("kitchen", TestSpecs.on());
        CommandId third = h.enqueue("lounge", TestSpecs.toggle());
        CommandId fourth = h.enqueue("home", TestSpecs.volumeUp(1));
        CommandId fifth = h.enqueue("home", TestSpecs.volumeUp(1));

        assertThat(sequence("kitchen", second)).isEqualTo(2L);
        assertThat(sequence("home", fifth)).isEqualTo(5L);
        assertThat(h.queues.outcomes().sequenceOf(first)).contains(1L);
        assertThat(h.queues.outcomes().sequenceOf(third)).contains(3L);
        assertThat(h.queues.outcomes().sequenceOf(fourth)).contains(4L);
        assertThat(h.outcome(first)).isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(h.outcome(fourth)).isEqualTo(new Outcome.Merged(fifth));
        assertThat(h.queues.outcomes().sequenceOf(new CommandId(new UUID(9, 9)))).isEmpty();
    }

    @Test
    void aQueueThatIsFullTakesASequenceNumberButNoOtherEffect() {
        for (int i = 0; i < QueuePlanner.MAX_QUEUED; i++) {
            h.enqueue("lounge", lighting("c" + i));
        }
        long seq = h.store.seq();

        assertThatThrownBy(() -> h.enqueue("lounge", lighting("over")))
            .isInstanceOf(CommandRejectedException.class);

        assertThat(h.store.seq()).isEqualTo(seq);
        assertThat(sequence("kitchen", h.enqueue("kitchen", lighting("next")))).isEqualTo(QueuePlanner.MAX_QUEUED + 2L);
    }

    @Test
    void sweepValidatesItsParts() {
        assertThat(new Sweep(0, Optional.empty()).superseded()).isZero();
        assertThatIllegalArgumentException().isThrownBy(() -> new Sweep(-1, Optional.empty()));
        assertThatNullPointerException().isThrownBy(() -> new Sweep(0, null));
    }

    // Concurrency

    @Test
    void enqueuesRacingTheSweepAreSupersededExactlyWhenAcceptedBeforeInto() {
        QueueHarness race = new QueueHarness("home", "r1", "r2", "r3", "r4");
        List<String> rooms = List.of("r1", "r2", "r3", "r4");
        CountDownLatch before = new CountDownLatch(rooms.size());
        CountDownLatch intoAccepted = new CountDownLatch(1);
        Map<String, List<CommandId>> accepted = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> enqueuers = new ArrayList<>();
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        for (String room : rooms) {
            enqueuers.add(CompletableFuture.runAsync(() -> {
                List<CommandId> ids = new ArrayList<>();
                for (int i = 0; i < 6; i++) {
                    ids.add(race.enqueue(room, lighting("n" + i)));
                }
                before.countDown();
                awaitUnchecked(intoAccepted);
                for (int i = 0; i < 10; i++) {
                    ids.add(race.enqueue(room, lighting("n" + (6 + i))));
                }
                accepted.put(room, ids);
            }, threads));
        }
        assertThat(awaitUnchecked(before)).isTrue();
        CommandId into = race.enqueue("home", lighting("all-off"));
        intoAccepted.countDown();

        int removed = 0;
        for (String room : rooms) {
            removed += race.queues.supersedeQueued(QueueHarness.room(room), LIGHTING, into).superseded();
        }
        CompletableFuture.allOf(enqueuers.toArray(CompletableFuture[]::new))
            .orTimeout(PATIENCE.toSeconds(), TimeUnit.SECONDS).join();
        threads.shutdown();

        long intoSequence = race.queues.queueFor(QueueHarness.room("home")).orElseThrow().sequenceOf(into)
            .orElseThrow();
        int lower = 0;
        int higher = 0;
        for (String room : rooms) {
            for (CommandId id : accepted.get(room)) {
                long seq = race.queues.queueFor(QueueHarness.room(room)).orElseThrow().sequenceOf(id)
                    .or(() -> race.queues.outcomes().sequenceOf(id)).orElseThrow();
                CommandStatus status = race.queues.status(id).orElseThrow();
                if (seq < intoSequence) {
                    lower++;
                    assertThat(status.outcome()).isEqualTo(new Outcome.Superseded(into));
                } else {
                    higher++;
                    assertThat(status.phase()).isEqualTo(CommandStatus.Phase.QUEUED);
                }
            }
        }
        assertThat(lower).isEqualTo(24);
        assertThat(higher).isEqualTo(40);
        assertThat(removed).isEqualTo(lower);
    }

    private static boolean awaitUnchecked(CountDownLatch latch) {
        try {
            return latch.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the test's latch", e);
        }
    }
}
