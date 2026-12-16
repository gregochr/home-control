package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.Bounded;
import org.junit.jupiter.api.Test;

/**
 * What a command reaches through its context: the ledger over the service's queues, and the one that throws for a
 * context made without queues.
 */
class CommandLedgerTest {

    private static final CommandFamily LIGHTING = CommandFamily.of(TestSpecs.LIGHTING);
    private static final Duration WAIT = Duration.ofSeconds(5);

    private final QueueHarness h = new QueueHarness("lounge", "kitchen", "home");
    private final ResourceId lounge = QueueHarness.room("lounge");
    private final CommandLedger ledger = new QueuesLedger(h.queues);

    // The ledger over the queues

    @Test
    void recordedAndNewerAppliedAreTheQueuesAppliedLedger() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId newer = h.enqueue("home", TestSpecs.off());
        assertThat(ledger.newerApplied(lounge, LIGHTING, older)).isFalse();

        ledger.recordApplied(lounge, LIGHTING, newer);

        assertThat(ledger.newerApplied(lounge, LIGHTING, older)).isTrue();
        assertThat(h.queues.newerApplied(lounge, LIGHTING, older)).isTrue();
        assertThat(ledger.newerApplied(lounge, LIGHTING, newer)).isFalse();
    }

    @Test
    void clearSettlingGivesUpTheSettlingValuesAndRecomputesDesired() {
        h.report("lounge", Map.of("lighting", "off"));
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");

        ledger.clearSettling(lounge);

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void clearSettlingOfFamiliesGivesUpOnlyThoseFamiliesThroughTheLedger() {
        h.enqueue("lounge", TestSpecs.on());
        h.enqueue("lounge", TestSpecs.setVolume(30));
        h.runNext("lounge");
        h.runNext("lounge");

        ledger.clearSettling(lounge, Set.of(CommandFamily.of(TestSpecs.VOLUME)));

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        assertThat(h.state("lounge").desired()).doesNotContainKey("volume");
    }

    @Test
    void supersedeQueuedSweepsTheQueuedCommandsOfTheFamilyAcceptedBeforeInto() {
        CommandId toggle = h.enqueue("lounge", TestSpecs.toggle());
        CommandId into = h.enqueue("home", TestSpecs.off());

        Sweep swept = ledger.supersedeQueued(lounge, LIGHTING, into);

        assertThat(swept).isEqualTo(new Sweep(1, Optional.empty()));
        assertThat(h.outcome(toggle)).isEqualTo(new Outcome.Superseded(into));
    }

    @Test
    void runningBeforeNamesTheOlderRunningCommandThroughTheContextsLedger() {
        CommandId running = h.enqueue("lounge", TestSpecs.toggle());
        CommandId into = h.enqueue("home", TestSpecs.off());
        AtomicReference<Optional<CommandId>> during = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            during.set(context.ledger().runningBefore(lounge, LIGHTING, into));
            return new Outcome.Succeeded(false, null);
        };

        h.runNext("lounge");

        assertThat(during.get()).contains(running);
    }

    @Test
    void awaitCompletesWithTheFinalStatusOfACommandThatIsDone() {
        CommandId id = h.enqueue("lounge", TestSpecs.toggle());
        h.runNext("lounge");

        CompletableFuture<CommandStatus> done = ledger.await(id, WAIT);

        assertThat(done).isCompleted();
        assertThat(Bounded.result(done).phase()).isEqualTo(CommandStatus.Phase.FINAL);
        assertThat(Bounded.result(done).commandId()).isEqualTo(id);
    }

    @Test
    void awaitForwardsItsPatienceSoACommandThatIsStillRunningAnswersNotFinalAtOnceWithZero() {
        CommandId id = h.enqueue("lounge", TestSpecs.toggle());
        AtomicReference<CompletableFuture<CommandStatus>> during = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            during.set(context.ledger().await(command.id(), Duration.ZERO));
            h.scheduler.advance(Duration.ZERO);
            return new Outcome.Succeeded(false, null);
        };

        h.runNext("lounge");

        assertThat(during.get()).isCompleted();
        assertThat(Bounded.result(during.get()).commandId()).isEqualTo(id);
        assertThat(Bounded.result(during.get()).phase()).isNotEqualTo(CommandStatus.Phase.FINAL);
    }

    @Test
    void awaitOfAnUnknownCommandFails() {
        assertThat(ledger.await(new CommandId(new UUID(9, 9)), WAIT)).isCompletedExceptionally();
    }

    @Test
    void aRunningCommandReachesTheQueuesLedgerThroughItsContext() {
        CommandId older = h.enqueue("lounge", TestSpecs.toggle());
        CommandId newer = h.enqueue("home", TestSpecs.off());
        h.behaviour = (command, context) -> {
            if (command.id().equals(newer)) {
                context.ledger().recordApplied(lounge, LIGHTING, newer);
            }
            return new Outcome.Succeeded(false, null);
        };
        h.runNext("home");

        assertThat(h.queues.newerApplied(lounge, LIGHTING, older)).isTrue();
    }

    @Test
    void theLedgerValidatesWhatTheQueuesValidate() {
        CommandId into = h.enqueue("home", TestSpecs.off());
        ResourceId nowhere = QueueHarness.room("nowhere");

        assertThatIllegalArgumentException().isThrownBy(() -> ledger.recordApplied(nowhere, LIGHTING, into))
            .withMessageContaining("hue:rooms/nowhere");
        assertThatIllegalArgumentException().isThrownBy(() -> ledger.newerApplied(nowhere, LIGHTING, into));
        assertThatIllegalArgumentException().isThrownBy(() -> ledger.clearSettling(nowhere));
        assertThatIllegalArgumentException().isThrownBy(() -> ledger.clearSettling(nowhere, Set.of(LIGHTING)));
        assertThatIllegalArgumentException().isThrownBy(() -> ledger.supersedeQueued(nowhere, LIGHTING, into));
        assertThatIllegalArgumentException().isThrownBy(() -> ledger.runningBefore(nowhere, LIGHTING, into));
        assertThatNullPointerException().isThrownBy(() -> new QueuesLedger(null)).withMessage("queues");
    }

    // The ledger of a context made without queues

    @Test
    void theUnavailableLedgerThrowsOnEveryMethod() {
        CommandLedger none = CommandLedger.unavailable();
        CommandId id = new CommandId(new UUID(1, 1));
        ThrowingCallable[] calls = {
            () -> none.recordApplied(lounge, LIGHTING, id),
            () -> none.newerApplied(lounge, LIGHTING, id),
            () -> none.clearSettling(lounge),
            () -> none.clearSettling(lounge, Set.of(LIGHTING)),
            () -> none.supersedeQueued(lounge, LIGHTING, id),
            () -> none.runningBefore(lounge, LIGHTING, id),
            () -> none.await(id, WAIT),
            () -> none.pointAimed(lounge, id, 1.0)
        };

        for (ThrowingCallable call : calls) {
            assertThatIllegalStateException().isThrownBy(call).withMessageContaining("without queues");
        }
    }
}
