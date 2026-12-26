package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/**
 * An outcome is recorded before the queue republishes the view that status reads look at. These tests read inside
 * that window, from hooks the queue calls while it publishes, and between the two reads a status makes.
 */
class StatusAfterFinalTest {

    /** A status read, and whether the command's outcome was in the store when it was made. */
    private record Reading(boolean recorded, Optional<CommandStatus> status) {
    }

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");

    /** Reads {@code id}'s status every time the queue reads the reported state. */
    private List<Reading> watch(CommandId id) {
        List<Reading> readings = new ArrayList<>();
        h.projection.onRead(() -> readings.add(
            new Reading(h.queues.outcomes().find(id).isPresent(), h.queues.status(id))));
        return readings;
    }

    private static List<CommandStatus.Phase> afterRecording(List<Reading> readings) {
        return readings.stream().filter(Reading::recorded)
            .map(reading -> reading.status().orElseThrow().phase()).toList();
    }

    @Test
    void aRecordedOutcomeWinsOverTheViewThatStillShowsTheCommandRunning() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        // Waits behind, in another family, so publishing after the success still reads the reported state.
        h.enqueue("lounge", FakeCommandSpec.named("group").family(TestSpecs.GROUPING).build());
        List<Reading> readings = watch(id);
        h.behaviour = (command, context) -> {
            readings.add(new Reading(false, h.queues.status(id)));
            return new Outcome.Succeeded(false, null);
        };

        h.runNext("lounge");

        assertThat(readings).allSatisfy(reading -> assertThat(reading.status()).isPresent());
        assertThat(readings.stream().map(reading -> reading.status().orElseThrow().phase()).toList())
            .as("never back from final").isSorted().contains(CommandStatus.Phase.RUNNING);
        assertThat(afterRecording(readings)).isNotEmpty().containsOnly(CommandStatus.Phase.FINAL);
        assertThat(readings.getLast().status().orElseThrow().outcome()).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aCommandThatFinishesBetweenTheTwoReadsReadsAsFinal() {
        HookedSpec spec = new HookedSpec();
        CommandId id = h.enqueue("lounge", spec);
        // Runs after the status has taken the view, which shows the command queued, and before it looks in the store.
        spec.onNextName(() -> h.runNext("lounge"));

        CommandStatus status = h.queues.status(id).orElseThrow();

        assertThat(status.phase()).isEqualTo(CommandStatus.Phase.FINAL);
        assertThat(status.outcome()).isInstanceOf(Outcome.Succeeded.class);
    }

    @Test
    void aSupersededCommandReadsAsQueuedUntilTheCommandThatReplacedItCanBeRead() {
        CommandId first = h.enqueue("lounge", TestSpecs.on());
        List<Reading> readings = watch(first);

        CommandId second = h.enqueue("lounge", TestSpecs.off());

        assertThat(afterRecording(readings)).isNotEmpty().containsOnly(CommandStatus.Phase.QUEUED);
        assertThat(h.queues.status(first).orElseThrow().outcome()).isEqualTo(new Outcome.Superseded(second));
        assertThat(h.queues.status(second)).isPresent();
    }

    @Test
    void aCommandSweptAwayForOneThatCanBeReadIsFinalAtOnce() {
        CommandId swept = h.enqueue("kitchen", TestSpecs.on());
        CommandId into = h.enqueue("lounge", TestSpecs.on());
        // Accepted later, so the sweep keeps it and the queue still has a family to publish.
        h.enqueue("kitchen", TestSpecs.light("colour"));
        List<Reading> readings = watch(swept);

        h.queues.supersedeQueued(QueueHarness.room("kitchen"), CommandFamily.of(TestSpecs.LIGHTING), into);

        assertThat(afterRecording(readings)).isNotEmpty().containsOnly(CommandStatus.Phase.FINAL);
        assertThat(readings.getLast().status().orElseThrow().outcome()).isEqualTo(new Outcome.Superseded(into));
    }

    @Test
    void aCommandSweptAwayForOneThatHasAlreadyFinishedIsFinalAtOnce() {
        CommandId swept = h.enqueue("kitchen", TestSpecs.on());
        CommandId into = h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        h.enqueue("kitchen", TestSpecs.light("colour"));
        List<Reading> readings = watch(swept);

        h.queues.supersedeQueued(QueueHarness.room("kitchen"), CommandFamily.of(TestSpecs.LIGHTING), into);

        assertThat(afterRecording(readings)).isNotEmpty().containsOnly(CommandStatus.Phase.FINAL);
        assertThat(readings.getLast().status().orElseThrow().outcome()).isEqualTo(new Outcome.Superseded(into));
    }

    @Test
    void anExecutorsSupersededOutcomeWinsOverTheRunningViewOnceItsSurvivorCanBeRead() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        CommandId into = h.enqueue("kitchen", TestSpecs.on());
        // Waits behind, in another family, so publishing after the result still reads the reported state.
        h.enqueue("lounge", FakeCommandSpec.named("group").family(TestSpecs.GROUPING).build());
        h.behaviour = (command, context) -> new Outcome.Superseded(into);
        List<Reading> readings = watch(id);

        h.runNext("lounge");

        assertThat(afterRecording(readings)).isNotEmpty().containsOnly(CommandStatus.Phase.FINAL);
        assertThat(readings.getLast().status().orElseThrow().outcome()).isEqualTo(new Outcome.Superseded(into));
    }

    @Test
    void anExecutorsSupersededOutcomeWaitsForASurvivorThatCannotBeReadYet() {
        CommandId id = h.enqueue("lounge", TestSpecs.on());
        h.enqueue("lounge", FakeCommandSpec.named("group").family(TestSpecs.GROUPING).build());
        // A service is told of a command before the queues publish it, so its executor can name it this early.
        CommandId unpublished = new CommandId(new UUID(1, 1));
        h.behaviour = (command, context) -> new Outcome.Superseded(unpublished);
        List<Reading> readings = watch(id);

        h.runNext("lounge");

        assertThat(afterRecording(readings)).isNotEmpty().containsOnly(CommandStatus.Phase.RUNNING);
        assertThat(h.queues.status(id).orElseThrow().outcome()).isEqualTo(new Outcome.Superseded(unpublished));
    }

    @Test
    void aCommandOfAnAbandonedQueueIsNotUnknownWhileItsOutcomeIsBeingRecorded() {
        HookedSpec spec = new HookedSpec();
        CommandId id = h.enqueue("lounge", spec);
        AtomicReference<Optional<CommandStatus>> seen = new AtomicReference<>();
        AtomicReference<CompletableFuture<CommandStatus>> waiting = new AtomicReference<>();
        // Recording reads the name before the outcome is in the store, after the queue was abandoned.
        spec.onNextName(() -> {
            seen.set(h.queues.status(id));
            waiting.set(h.queues.outcomes().await(id, Duration.ofSeconds(1)));
        });

        h.queues.queueFor(QueueHarness.room("lounge")).orElseThrow().settleWithoutLock();

        assertThat(seen.get().orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(waiting.get()).as("the wait knew the command, and the settle woke it").isCompleted();
        assertThat(waiting.get().join().outcome()).isInstanceOf(Outcome.DroppedStale.class);
        assertThat(h.queues.status(id).orElseThrow().outcome()).isInstanceOf(Outcome.DroppedStale.class);
    }
}
