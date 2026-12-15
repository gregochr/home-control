package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;
import java.util.UUID;

import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValueTypesTest {

    private static final CommandId ID = new CommandId(new UUID(0, 1));
    private static final CommandId OTHER = new CommandId(new UUID(0, 2));

    @Test
    void aFamilyNameHasTheResourceKeyShapeWithHyphens() {
        assertThat(CommandFamily.of("all-off").name()).isEqualTo("all-off");
        assertThat(CommandFamily.of("a").toString()).isEqualTo("a");
        assertThat(CommandFamily.of("a" + "b".repeat(31)).name()).hasSize(32);
        assertThatIllegalArgumentException().isThrownBy(() -> CommandFamily.of("a" + "b".repeat(32)));
        assertThatNullPointerException().isThrownBy(() -> CommandFamily.of(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "A", "1a", "-a", "a b", "a_b", "a/b"})
    void badFamilyNamesAreRejected(String name) {
        assertThatIllegalArgumentException().isThrownBy(() -> CommandFamily.of(name));
    }

    @Test
    void aCommandIdParsesOnlyTheCanonicalForm() {
        String text = "123e4567-e89b-42d3-a456-426614174000";
        assertThat(CommandId.parse(text)).contains(new CommandId(UUID.fromString(text)));
        assertThat(CommandId.parse(text).orElseThrow()).hasToString(text);
        assertThat(CommandId.parse(text.toUpperCase())).isEmpty();
        assertThat(CommandId.parse("1-1-1-1-1")).isEmpty();
        assertThat(CommandId.parse("123e4567-e89b-42d3-a456-42661417400")).isEmpty();
        assertThat(CommandId.parse("123e4567-e89b-42d3-a456-42661417400g")).isEmpty();
        assertThat(CommandId.parse("")).isEmpty();
        assertThat(CommandId.parse(null)).isEmpty();
        assertThatNullPointerException().isThrownBy(() -> new CommandId(null));
    }

    @Test
    void outcomesMapToCommandEvents() {
        assertThat(new Outcome.Succeeded(false, null).event(ID, "on")).isEqualTo(
            new CommandEventData(ID.toString(), "on", CommandEventStatus.SUCCEEDED, null, null, null));
        assertThat(new Outcome.Succeeded(true, null).event(ID, "on")).isEqualTo(
            new CommandEventData(ID.toString(), "on", CommandEventStatus.SUCCEEDED, null, true, null));
        assertThat(new Outcome.Failed(Problems.internal()).event(ID, "on")).isEqualTo(
            new CommandEventData(ID.toString(), "on", CommandEventStatus.FAILED, null, null, Problems.internal()));
        assertThat(new Outcome.DroppedStale().event(ID, "on")).isEqualTo(
            new CommandEventData(ID.toString(), "on", CommandEventStatus.DROPPED_STALE, null, null, null));
        assertThat(new Outcome.Abandoned().event(ID, "on")).isEqualTo(
            new CommandEventData(ID.toString(), "on", CommandEventStatus.ABANDONED, null, null, null));
        assertThat(new Outcome.Superseded(OTHER).event(ID, "on")).isEqualTo(
            new CommandEventData(ID.toString(), "on", CommandEventStatus.SUPERSEDED, OTHER.toString(), null, null));
        assertThat(new Outcome.Merged(OTHER).event(ID, "on")).isEqualTo(
            new CommandEventData(ID.toString(), "on", CommandEventStatus.MERGED, OTHER.toString(), null, null));
        assertThat(new Outcome.Cancelled(CancelReason.OVERRIDDEN, OTHER).event(ID, "ramp")).isEqualTo(
            CommandEventData.cancelled(ID.toString(), "ramp", CancelReason.OVERRIDDEN, OTHER.toString()));
        assertThat(new Outcome.Cancelled(CancelReason.DELETED, null).event(ID, "ramp")).isEqualTo(
            CommandEventData.cancelled(ID.toString(), "ramp", CancelReason.DELETED, null));
    }

    @Test
    void aCancelledOutcomeIsTerminalPointsAtNoSurvivorAndNeedsAReason() {
        Outcome.Cancelled cancelled = new Outcome.Cancelled(CancelReason.ALL_OFF, null);
        assertThat(cancelled.survivor()).isEmpty();
        assertThat(cancelled.terminal()).isTrue();
        assertThat(cancelled.redirected(OTHER)).isSameAs(cancelled);
        assertThat(cancelled.event(ID, "ramp").status()).isEqualTo(CommandEventStatus.CANCELLED);
        assertThatNullPointerException().isThrownBy(() -> new Outcome.Cancelled(null, OTHER));
    }

    @Test
    void onlyMergeAndSupersessionPointAtASurvivorAndAreNotTerminal() {
        assertThat(new Outcome.Succeeded(false, null).survivor()).isEmpty();
        assertThat(new Outcome.Failed(Problems.internal()).survivor()).isEmpty();
        assertThat(new Outcome.DroppedStale().survivor()).isEmpty();
        assertThat(new Outcome.Abandoned().survivor()).isEmpty();
        assertThat(new Outcome.Abandoned().terminal()).isTrue();
        assertThat(new Outcome.Merged(OTHER).survivor()).contains(OTHER);
        assertThat(new Outcome.Superseded(OTHER).survivor()).contains(OTHER);
        assertThat(new Outcome.Succeeded(true, null).terminal()).isTrue();
        assertThat(new Outcome.Failed(Problems.internal()).terminal()).isTrue();
        assertThat(new Outcome.DroppedStale().terminal()).isTrue();
        assertThat(new Outcome.Merged(OTHER).terminal()).isFalse();
        assertThat(new Outcome.Superseded(OTHER).terminal()).isFalse();
    }

    @Test
    void redirectingKeepsTheKindAndOnlyLinkedOutcomesChange() {
        assertThat(new Outcome.Merged(ID).redirected(OTHER)).isEqualTo(new Outcome.Merged(OTHER));
        assertThat(new Outcome.Superseded(ID).redirected(OTHER)).isEqualTo(new Outcome.Superseded(OTHER));
        assertThat(new Outcome.DroppedStale().redirected(OTHER)).isEqualTo(new Outcome.DroppedStale());
        assertThat(new Outcome.Abandoned().redirected(OTHER)).isEqualTo(new Outcome.Abandoned());
        assertThat(new Outcome.Succeeded(false, 1).redirected(OTHER)).isEqualTo(new Outcome.Succeeded(false, 1));
    }

    @Test
    void outcomesAndCombinationsRejectNulls() {
        assertThatNullPointerException().isThrownBy(() -> new Outcome.Failed(null));
        assertThatNullPointerException().isThrownBy(() -> new Outcome.Merged(null));
        assertThatNullPointerException().isThrownBy(() -> new Outcome.Superseded(null));
        assertThatNullPointerException().isThrownBy(() -> new Combination.Merged(null));
    }

    @Test
    void aStatusHasAnOutcomeExactlyWhenItIsFinal() {
        CommandStatus queued = new CommandStatus(ID, "on", CommandStatus.Phase.QUEUED, null);
        CommandStatus done = new CommandStatus(ID, "on", CommandStatus.Phase.FINAL, new Outcome.DroppedStale());
        CommandStatus merged = new CommandStatus(ID, "on", CommandStatus.Phase.FINAL, new Outcome.Merged(OTHER));
        assertThat(queued.terminal()).isFalse();
        assertThat(done.terminal()).isTrue();
        assertThat(merged.terminal()).isFalse();
        assertThatIllegalArgumentException().isThrownBy(
            () -> new CommandStatus(ID, "on", CommandStatus.Phase.FINAL, null));
        assertThatIllegalArgumentException().isThrownBy(
            () -> new CommandStatus(ID, "on", CommandStatus.Phase.RUNNING, new Outcome.DroppedStale()));
        assertThatNullPointerException().isThrownBy(
            () -> new CommandStatus(null, "on", CommandStatus.Phase.QUEUED, null));
        assertThatNullPointerException().isThrownBy(
            () -> new CommandStatus(ID, null, CommandStatus.Phase.QUEUED, null));
        assertThatNullPointerException().isThrownBy(() -> new CommandStatus(ID, "on", null, null));
    }

    @Test
    void theDefaultTimingsAreThirtySecondsAndThreeSeconds() {
        assertThat(QueueConfig.DEFAULT.maxRun()).isEqualTo(Duration.ofSeconds(30));
        assertThat(QueueConfig.DEFAULT.settleTimeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(QueueConfig.DEFAULT.livenessLimit()).isEqualTo(Duration.ofSeconds(60));
        assertThat(CommandQueues.DEFAULT_DRAIN).isEqualTo(Duration.ofSeconds(8));
        assertThat(CommandQueues.JOIN_BUDGET).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void timingsMustBePositive() {
        assertThatIllegalArgumentException().isThrownBy(() -> new QueueConfig(Duration.ZERO, Duration.ofSeconds(1)));
        assertThatIllegalArgumentException().isThrownBy(
            () -> new QueueConfig(Duration.ofSeconds(-1), Duration.ofSeconds(1)));
        assertThatIllegalArgumentException().isThrownBy(() -> new QueueConfig(Duration.ofSeconds(1), Duration.ZERO));
        assertThatIllegalArgumentException().isThrownBy(
            () -> new QueueConfig(Duration.ofSeconds(1), Duration.ofSeconds(-1)));
        assertThatNullPointerException().isThrownBy(() -> new QueueConfig(null, Duration.ofSeconds(1)));
        assertThatNullPointerException().isThrownBy(() -> new QueueConfig(Duration.ofSeconds(1), null));
    }

    @Test
    void theQueuesRaiseTheRightProblems() {
        assertThat(Problems.shuttingDown().problem().type()).isEqualTo(ProblemType.SHUTTING_DOWN);
        assertThat(Problems.unknownCommand().problem().type()).isEqualTo(ProblemType.NOT_FOUND);
        assertThat(Problems.internal().type()).isEqualTo(ProblemType.INTERNAL);
    }

    @Test
    void aQueuedCommandAndAnExecutionContextRejectNulls() {
        org.gregochr.home.platform.core.ResourceId resource = QueueHarness.room("lounge");
        java.time.Instant now = java.time.Instant.EPOCH;
        CommandSpec spec = TestSpecs.on();
        assertThatNullPointerException().isThrownBy(() -> new QueuedCommand(null, ID, resource, now, "c"));
        assertThatNullPointerException().isThrownBy(() -> new QueuedCommand(spec, null, resource, now, "c"));
        assertThatNullPointerException().isThrownBy(() -> new QueuedCommand(spec, ID, null, now, "c"));
        assertThatNullPointerException().isThrownBy(() -> new QueuedCommand(spec, ID, resource, null, "c"));
        assertThatNullPointerException().isThrownBy(() -> new QueuedCommand(spec, ID, resource, now, null));
        java.time.Clock clock = java.time.Clock.systemUTC();
        java.util.function.LongSupplier ticker = () -> 0L;
        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, null, clock, ticker, 0L,
            CommandLedger.unavailable()));
        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, resource, null, ticker,
            0L, CommandLedger.unavailable()));
        assertThatNullPointerException().isThrownBy(() -> new ExecutionContext(null, null, resource, clock, null,
            0L, CommandLedger.unavailable()));
    }
}
