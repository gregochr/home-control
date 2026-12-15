package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class ResourceQueueTest {

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");

    private static FakeCommandSpec toggleWithoutCancelling() {
        return FakeCommandSpec.named("toggle").family(TestSpecs.LIGHTING).dependsOn(TestSpecs.LIGHTING)
            .readsAtRunTime().desired(before -> before == null ? null : "on".equals(before) ? "off" : "on").build();
    }

    private static FakeCommandSpec setBrightness(int level) {
        return FakeCommandSpec.named("brightness").family("brightness").desired(before -> level).build();
    }

    private static Outcome.Executed ok() {
        return new Outcome.Succeeded(false, null);
    }

    // Run-time reads

    @Test
    void aSingleToggleFromOffTargetsOn() {
        h.report("lounge", Map.of("lighting", "off"));
        h.enqueue("lounge", TestSpecs.toggle());

        assertThat(h.runNext("lounge")).isTrue();

        QueueHarness.Seen seen = h.seen.getFirst();
        assertThat(seen.before()).isEqualTo("off");
        assertThat(seen.target()).isEqualTo("on");
        assertThat(seen.context().target()).isEqualTo("on");
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
    }

    @Test
    void twoQueuedTogglesTargetOnThenOff() {
        h.report("lounge", Map.of("lighting", "off"));
        h.enqueue("lounge", toggleWithoutCancelling());
        h.enqueue("lounge", toggleWithoutCancelling());
        assertThat(h.desired("lounge", "lighting")).isEqualTo("off");

        h.runNext("lounge");
        h.runNext("lounge");

        assertThat(h.seen).extracting(QueueHarness.Seen::target).containsExactly("on", "off");
        assertThat(h.seen).extracting(QueueHarness.Seen::before).containsExactly("off", "on");
    }

    @Test
    void commandsQueuedAfterTheHeadDoNotAffectItsBefore() {
        h.report("lounge", Map.of("lighting", "off"));
        h.enqueue("lounge", toggleWithoutCancelling());
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(h.seen.getFirst().before()).isEqualTo("off");
        assertThat(h.seen.getFirst().target()).isEqualTo("on");
    }

    @Test
    void theFrozenBeforeIsNotChangedByAnEventWhileTheCommandRuns() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        AtomicReference<Object> readAfterTheEvent = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            started.countDown();
            proceed.await();
            readAfterTheEvent.set(context.before());
            return ok();
        };
        h.report("lounge", Map.of("lighting", "off"));
        h.queues.start();
        CommandId id = h.enqueue("lounge", TestSpecs.toggle());
        assertThat(started.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        h.report("lounge", Map.of("lighting", "on"));
        assertThat(h.state("lounge").reported()).isEqualTo(Map.of("lighting", "on"));
        proceed.countDown();

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(id).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));
        assertThat(readAfterTheEvent.get()).isEqualTo("off");
        assertThat(h.seen.getFirst().before()).isEqualTo("off");
        assertThat(h.seen.getFirst().target()).isEqualTo("on");
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void aGroupToggleQueuedAfterAGroupReadsTheGroupsTargetAndBothRun() {
        h.report("lounge", Map.of("grouping", "alone"));
        CommandId group = h.enqueue("lounge", TestSpecs.group());
        CommandId toggle = h.enqueue("lounge", TestSpecs.groupToggle());

        h.runNext("lounge");
        h.runNext("lounge");

        assertThat(h.seen).extracting(QueueHarness.Seen::command).containsExactly("group", "group-toggle");
        assertThat(h.seen.get(1).before()).isEqualTo("grouped");
        assertThat(h.seen.get(1).target()).isEqualTo("alone");
        assertThat(h.outcome(group)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(h.outcome(toggle)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void anEventBeforeTheOutcomeIsRecordedDoesNotChangeTheSettledValue() {
        h.report("lounge", Map.of("lighting", "off"));
        h.behaviour = (command, context) -> {
            h.report("lounge", Map.of("lighting", "dimmed"));
            return ok();
        };
        h.enqueue("lounge", TestSpecs.toggle());

        h.runNext("lounge");

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        assertThat(h.state("lounge").reported()).isEqualTo(Map.of("lighting", "dimmed"));
    }

    @Test
    void aCommandWithNoFamilyGetsNoBeforeAndNoTarget() {
        h.enqueue("lounge", TestSpecs.favourite());

        h.runNext("lounge");

        assertThat(h.seen.getFirst().before()).isNull();
        assertThat(h.seen.getFirst().target()).isNull();
        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void theContextCarriesTheResourceTheClockAndTheDeadline() {
        h.enqueue("lounge", TestSpecs.favourite());
        h.scheduler.advance(Duration.ofSeconds(2));

        h.runNext("lounge");

        ExecutionContext context = h.seen.getFirst().context();
        assertThat(context.resource()).isEqualTo(QueueHarness.room("lounge"));
        assertThat(context.clock()).isSameAs(h.clock);
        assertThat(context.runDeadline().remaining()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void theDeadlineIsStartPlusMaxRun() {
        QueueHarness custom = new QueueHarness(new QueueConfig(Duration.ofSeconds(7), Duration.ofSeconds(3)),
            "lounge");
        custom.enqueue("lounge", TestSpecs.favourite());

        custom.runNext("lounge");

        assertThat(custom.seen.getFirst().context().runDeadline().remaining()).isEqualTo(Duration.ofSeconds(7));
    }

    // Staleness

    @Test
    void aCommandExactlyAtItsStaleLimitStillRuns() {
        h.enqueue("lounge", TestSpecs.favourite());
        h.scheduler.advance(TestSpecs.FIVE_SECONDS);

        h.runNext("lounge");

        assertThat(h.seen).hasSize(1);
    }

    @Test
    void aCommandJustOverItsStaleLimitIsDropped() {
        CommandId id = h.enqueue("lounge", TestSpecs.favourite());
        h.scheduler.advance(TestSpecs.FIVE_SECONDS.plusMillis(1));

        assertThat(h.runNext("lounge")).isTrue();

        assertThat(h.seen).isEmpty();
        assertThat(h.outcome(id)).isEqualTo(new Outcome.DroppedStale());
        assertThat(h.state("lounge").pendingCommandId()).isNull();
    }

    @Test
    void runNextOnAnEmptyQueueDoesNothing() {
        assertThat(h.runNext("lounge")).isFalse();
        assertThat(h.seen).isEmpty();
    }

    @Test
    void theRunningCommandIsNeverSupersededByACommandEnqueuedWhileItRuns() {
        AtomicReference<CommandId> late = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            if (command.spec().name().equals("on")) {
                late.set(h.enqueue("lounge", TestSpecs.off()));
            }
            return ok();
        };
        CommandId first = h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(h.outcome(first)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(h.queues.status(late.get()).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        h.runNext("lounge");
        assertThat(h.outcome(late.get())).isEqualTo(new Outcome.Succeeded(false, null));
    }

    // The worker

    @Test
    void anExecutorErrorBecomesAnInternalFailureAndTheLoopContinues() {
        h.behaviour = (command, context) -> {
            if (command.spec().name().equals("on")) {
                throw new StackOverflowError("secret detail");
            }
            return ok();
        };
        CommandId bad = h.enqueue("lounge", TestSpecs.on());
        CommandId good = h.enqueue("lounge", TestSpecs.group());

        h.runNext("lounge");
        h.runNext("lounge");

        Outcome.Failed failed = (Outcome.Failed) h.outcome(bad);
        assertThat(failed.problem().type()).isEqualTo(ProblemType.INTERNAL);
        assertThat(failed.problem().detail()).doesNotContain("secret");
        assertThat(h.outcome(good)).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aStrayInterruptedExceptionOutsideShutdownBecomesAnInternalFailure() {
        h.behaviour = (command, context) -> {
            throw new InterruptedException("stray");
        };
        CommandId id = h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(((Outcome.Failed) h.outcome(id)).problem().type()).isEqualTo(ProblemType.INTERNAL);
    }

    @Test
    void anExecutorThatReturnsNothingBecomesAnInternalFailure() {
        h.behaviour = (command, context) -> null;
        CommandId id = h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(((Outcome.Failed) h.outcome(id)).problem().type()).isEqualTo(ProblemType.INTERNAL);
    }

    @Test
    void theMdcIsSetDuringExecuteAndClearedAfter() {
        List<String> during = new ArrayList<>();
        h.behaviour = (command, context) -> {
            during.add(MDC.get("client") + "|" + MDC.get("command") + "|" + MDC.get("resource"));
            return ok();
        };
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(during).containsExactly("test-client|on|hue:rooms/lounge");
        assertThat(MDC.get("client")).isNull();
        assertThat(MDC.get("command")).isNull();
        assertThat(MDC.get("resource")).isNull();
    }

    @Test
    void theMdcIsClearedEvenWhenTheExecutorThrows() {
        h.behaviour = (command, context) -> {
            throw new IllegalStateException("boom");
        };
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(MDC.get("client")).isNull();
    }

    @Test
    void aMissingClientIdIsUnknown() {
        List<String> clients = new ArrayList<>();
        h.behaviour = (command, context) -> {
            clients.add(MDC.get("client"));
            return ok();
        };
        h.queues.enqueue(QueueHarness.room("lounge"), TestSpecs.on(), null);

        h.runNext("lounge");

        assertThat(clients).containsExactly("unknown");
    }

    @Test
    void theRealWorkerLoopRunsCommandsInOrder() {
        h.enqueue("lounge", TestSpecs.favourite());
        CommandId second = h.enqueue("lounge", TestSpecs.on());
        h.queues.start();

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(second).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));
        CommandId third = h.enqueue("lounge", TestSpecs.off());
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(h.queues.status(third).orElseThrow().phase())
            .isEqualTo(CommandStatus.Phase.FINAL));

        assertThat(h.seen).extracting(QueueHarness.Seen::command).containsExactly("favourite", "on", "off");
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void commandEventsCarryEachOutcome() {
        RecordingSubscriber sink = new RecordingSubscriber();
        Instant at = h.clock.instant();
        h.store.subscribe(null, sink);
        CommandId first = h.enqueue("lounge", TestSpecs.volumeUp(1));
        CommandId second = h.enqueue("lounge", TestSpecs.volumeUp(1));
        h.runNext("lounge");

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events().stream()
            .filter(event -> event.type() == EventType.COMMAND).map(event -> (CommandEventData) event.data()))
            .containsExactly(
                new CommandEventData(first.toString(), "volume-up", CommandEventStatus.MERGED, second.toString(),
                    null, null).withCaller("test-client", at, null, at),
                new CommandEventData(second.toString(), "volume-up", CommandEventStatus.SUCCEEDED, null, null,
                    null).withCaller("test-client", at, at, at)));
    }

    @Test
    void aRegisteredResourceAppearsInTheSnapshotBeforeAnyReport() {
        RecordingSubscriber sink = new RecordingSubscriber();
        h.store.subscribe(null, sink);

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(sink.events()).hasSize(1));

        assertThat(sink.events().getFirst().type()).isEqualTo(EventType.SNAPSHOT);
        assertThat(sink.events().getFirst().data().toString()).contains("rooms/lounge", "rooms/kitchen");
    }

    @Test
    void reportsGoThroughTheQueueAndEmitOneStateEvent() {
        long seq = h.store.seq();

        h.report("lounge", Map.of("lighting", "on"));

        assertThat(h.store.seq()).isEqualTo(seq + 1);
        assertThat(h.state("lounge").reported()).isEqualTo(Map.of("lighting", "on"));
    }
}
