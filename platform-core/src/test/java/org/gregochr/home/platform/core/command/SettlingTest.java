package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

class SettlingTest {

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");

    private static FakeCommandSpec setBrightness(int level) {
        return FakeCommandSpec.named("brightness").family("brightness").desired(before -> level).build();
    }

    private static Outcome.Executed ok() {
        return new Outcome.Succeeded(false, null);
    }

    // Settling

    @Test
    void theSecondToggleRaceTurnsTheLightsOffWhenNoEventHasArrivedYet() {
        h.report("lounge", Map.of("lighting", "off"));
        h.enqueue("lounge", TestSpecs.toggle());
        h.runNext("lounge");
        h.enqueue("lounge", TestSpecs.toggle());

        h.runNext("lounge");

        assertThat(h.seen).extracting(QueueHarness.Seen::target).containsExactly("on", "off");
        assertThat(h.desired("lounge", "lighting")).isEqualTo("off");
    }

    private static FakeCommandSpec appliedRegroup() {
        return FakeCommandSpec.named("regroup").family(TestSpecs.GROUPING).desired(before -> "grouped")
            .settlesOnApply().build();
    }

    // Settling on apply

    @Test
    void aSpecThatSettlesOnApplyLeavesNoSettlingAfterSuccess() {
        h.enqueue("lounge", appliedRegroup());

        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aSettlesOnApplySuccessStillClearsTheSettlingOfTheFamiliesItDependsOn() {
        h.enqueue("lounge", TestSpecs.group());
        h.runNext("lounge");
        assertThat(h.desired("lounge", "grouping")).isEqualTo("grouped");

        h.enqueue("lounge", FakeCommandSpec.named("regroup").family(TestSpecs.GROUPING).dependsOn(TestSpecs.GROUPING)
            .desired(before -> "grouped").settlesOnApply().build());
        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aRegroupAndAClearFromAnotherRoomBetweenTheRunAndTheSuccessLeaveNothingSettling() {
        h.behaviour = (command, context) -> {
            h.report("lounge", Map.of("grouping", "grouped"));
            h.queues.clearSettling(QueueHarness.room("kitchen"));
            h.queues.clearSettling(QueueHarness.room("lounge"));
            return new Outcome.Succeeded(false, "grouped");
        };
        h.enqueue("lounge", appliedRegroup());

        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aSpecThatDoesNotSettleOnApplyStillSettles() {
        h.enqueue("lounge", TestSpecs.group());

        h.runNext("lounge");

        assertThat(h.desired("lounge", "grouping")).isEqualTo("grouped");
        assertThat(h.scheduler.pendingTasks()).isEqualTo(1);
    }

    @Test
    void aMatchingReportClearsSettlingAndANonMatchingOneDoesNot() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");

        h.report("lounge", Map.of("lighting", "off"));
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");

        h.report("lounge", Map.of("lighting", "on"));
        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void theServiceDecidesWhatMatchesSoRoundingDoesNotDefeatSettling() {
        h.projection.settledBy((settling, reported) ->
            Math.abs(((Number) settling).doubleValue() - ((Number) reported).doubleValue()) < 1.0);
        h.enqueue("lounge", setBrightness(50));
        h.runNext("lounge");

        h.report("lounge", Map.of("brightness", 49.8));

        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void settlingEndsExactlyAtTheSettleTimeoutAndEmitsAStateEvent() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        long seqBefore = h.store.seq();

        h.scheduler.advance(Duration.ofMillis(2999));
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        assertThat(h.store.seq()).isEqualTo(seqBefore);

        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.store.seq()).isEqualTo(seqBefore + 1);
    }

    @Test
    void aSpecWithItsOwnSettleTimeoutKeepsDesiredUntilThatBoundary() {
        h.enqueue("lounge", FakeCommandSpec.named("fade").family("lighting").desired(before -> "on")
            .settleTimeout(Duration.ofSeconds(8)).build());
        h.runNext("lounge");
        long seqBefore = h.store.seq();

        h.scheduler.advance(Duration.ofMillis(7999));
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        assertThat(h.store.seq()).isEqualTo(seqBefore);

        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.store.seq()).isEqualTo(seqBefore + 1);
    }

    @Test
    void aSpecWithoutASettleTimeoutUsesTheQueuesThreeSeconds() {
        h.enqueue("lounge", FakeCommandSpec.named("plain").family("lighting").desired(before -> "on").build());
        h.runNext("lounge");

        h.scheduler.advance(Duration.ofMillis(2999));
        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");

        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void aLaterSuccessReplacesTheSettlingValueAndItsTimer() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        h.scheduler.advance(Duration.ofSeconds(2));
        h.enqueue("lounge", TestSpecs.off());
        h.runNext("lounge");
        assertThat(h.scheduler.pendingTasks()).isEqualTo(1);

        h.scheduler.advance(Duration.ofMillis(2999));
        assertThat(h.desired("lounge", "lighting")).isEqualTo("off");

        h.scheduler.advance(Duration.ofMillis(1));
        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void aDependentRelativeSuccessClearsSettling() {
        h.enqueue("lounge", TestSpecs.setVolume(10));
        h.runNext("lounge");
        assertThat(h.desired("lounge", "volume")).isEqualTo(10);

        h.enqueue("lounge", TestSpecs.volumeUp(1));
        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aRelativeSuccessThatDoesNotDependOnTheFamilyLeavesItSettling() {
        h.enqueue("lounge", TestSpecs.setVolume(10));
        h.runNext("lounge");

        h.enqueue("lounge", TestSpecs.plain("something-else"));
        h.runNext("lounge");

        assertThat(h.desired("lounge", "volume")).isEqualTo(10);
    }

    @Test
    void twoFamiliesSettleIndependently() {
        h.enqueue("lounge", TestSpecs.on());
        h.enqueue("lounge", TestSpecs.group());
        h.runNext("lounge");
        h.runNext("lounge");
        assertThat(h.state("lounge").desired()).containsEntry("lighting", "on").containsEntry("grouping", "grouped");

        h.report("lounge", Map.of("lighting", "on"));

        assertThat(h.state("lounge").desired()).containsOnlyKeys("grouping");
    }

    @Test
    void aFailureNeverSettles() {
        h.behaviour = (command, context) -> new Outcome.Failed(Problems.internal());
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aFailureAfterASettledSuccessKeepsTheSettling() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        h.behaviour = (command, context) -> new Outcome.Failed(Problems.internal());
        h.enqueue("lounge", TestSpecs.off());

        h.runNext("lounge");

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
    }

    @Test
    void clearSettlingGivesUpEverySettlingValue() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");

        h.queues.clearSettling(QueueHarness.room("lounge"));

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void clearingOneFamilyKeepsTheSettlingOfTheOthers() {
        h.enqueue("lounge", TestSpecs.on());
        h.enqueue("lounge", TestSpecs.setVolume(30));
        h.runNext("lounge");
        h.runNext("lounge");
        assertThat(h.scheduler.pendingTasks()).isEqualTo(2);

        h.queues.clearSettling(QueueHarness.room("lounge"), Set.of(CommandFamily.of(TestSpecs.VOLUME)));

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        assertThat(h.state("lounge").desired()).doesNotContainKey("volume");
        assertThat(h.scheduler.pendingTasks()).isEqualTo(1);
    }

    @Test
    void aClearedFamilyThatWasNotSettlingChangesNothing() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");

        h.queues.clearSettling(QueueHarness.room("lounge"), Set.of(CommandFamily.of(TestSpecs.VOLUME)));

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
        assertThat(h.scheduler.pendingTasks()).isEqualTo(1);
    }

    @Test
    void clearingFamiliesLeavesTheQueueLockFreeForAnotherThread() throws Exception {
        h.enqueue("lounge", TestSpecs.setVolume(30));
        h.runNext("lounge");
        h.queues.clearSettling(QueueHarness.room("lounge"), Set.of(CommandFamily.of(TestSpecs.VOLUME)));

        Thread other = Thread.ofVirtual().start(() -> h.enqueue("lounge", TestSpecs.on()));
        other.join(PATIENCE);

        assertThat(other.isAlive()).as("another thread could take the queue lock").isFalse();
    }

    @Test
    void clearingNoFamilyChangesNothing() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");

        h.queues.clearSettling(QueueHarness.room("lounge"), Set.of());

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
    }

    @Test
    void aFamilyClearedOnItsOwnLeavesAStaleSettleTimeoutHarmless() {
        h.enqueue("lounge", TestSpecs.setVolume(30));
        h.runNext("lounge");
        h.queues.clearSettling(QueueHarness.room("lounge"), Set.of(CommandFamily.of(TestSpecs.VOLUME)));
        assertThat(h.scheduler.pendingTasks()).isZero();
        long seq = h.store.seq();

        h.scheduler.advance(Duration.ofSeconds(10));

        assertThat(h.store.seq()).isEqualTo(seq);
    }

    @Test
    void theAppliedValueOverridesTheTargetForAClamp() {
        h.behaviour = (command, context) -> new Outcome.Succeeded(false, 40);
        h.enqueue("lounge", TestSpecs.setVolume(60));

        h.runNext("lounge");

        assertThat(h.desired("lounge", "volume")).isEqualTo(40);
    }

    @Test
    void aSuccessWithAnUnknownTargetSettlesNothing() {
        h.enqueue("lounge", TestSpecs.toggle());

        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aStaleSettleTimeoutDoesNothingAfterAClear() {
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");
        h.queues.clearSettling(QueueHarness.room("lounge"));
        long seq = h.store.seq();

        h.scheduler.advance(Duration.ofSeconds(10));

        assertThat(h.store.seq()).isEqualTo(seq);
    }

    // Desired and pending

    @Test
    void desiredIsFoldedPerFamilyOverQueuedCommandsAndPendingIsTheNewest() {
        h.report("lounge", Map.of("lighting", "off", "grouping", "alone"));
        CommandId first = h.enqueue("lounge", TestSpecs.on());
        CommandId second = h.enqueue("lounge", TestSpecs.group());

        assertThat(h.state("lounge").desired()).containsEntry("lighting", "on").containsEntry("grouping", "grouped");
        assertThat(h.state("lounge").pendingCommandId()).isEqualTo(second.toString());
        assertThat(h.queues.status(first).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void whileACommandRunsItsFrozenTargetIsInDesiredAndItIsPending() {
        AtomicReference<Object> during = new AtomicReference<>();
        AtomicReference<String> pending = new AtomicReference<>();
        h.behaviour = (command, context) -> {
            during.set(h.desired("lounge", "lighting"));
            pending.set(h.state("lounge").pendingCommandId());
            return ok();
        };
        CommandId id = h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(during.get()).isEqualTo("on");
        assertThat(pending.get()).isEqualTo(id.toString());
        assertThat(h.state("lounge").pendingCommandId()).isNull();
    }

    @Test
    void aFailureRecomputesDesiredFromTheCommandsStillQueued() {
        h.behaviour = (command, context) -> new Outcome.Failed(Problems.internal());
        h.report("lounge", Map.of("lighting", "off"));
        h.enqueue("lounge", TestSpecs.on());
        h.enqueue("lounge", TestSpecs.light("mirek"));

        h.runNext("lounge");

        assertThat(h.desired("lounge", "lighting")).isEqualTo("light[mirek]");
    }

    @Test
    void anOutcomeOfAMergedCommandIsRecordedAndTheSurvivorRuns() {
        CommandId first = h.enqueue("lounge", TestSpecs.volumeUp(1));
        CommandId second = h.enqueue("lounge", TestSpecs.volumeUp(1));

        assertThat(h.outcome(first)).isEqualTo(new Outcome.Merged(second));
        h.runNext("lounge");
        assertThat(h.seen).hasSize(1);
        assertThat(h.queues.status(second).orElseThrow().outcome()).isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aFullQueueRecordsNoOutcomesAndEmitsNoEvents() {
        for (int i = 0; i < 16; i++) {
            h.enqueue("lounge", TestSpecs.plain("p" + i));
        }
        long seq = h.store.seq();
        ResourceId lounge = QueueHarness.room("lounge");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> h.queues.enqueue(lounge, TestSpecs.plain("p17"),
            "c")).hasMessage("Queue full");

        assertThat(h.store.seq()).isEqualTo(seq);
        assertThat(h.ids.get()).isEqualTo(17);
    }

    @Test
    void aSuccessWithNoTargetReplacesAnEarlierSettlingValueWithNothing() {
        h.enqueue("lounge", TestSpecs.off());
        h.runNext("lounge");
        assertThat(h.desired("lounge", "lighting")).isEqualTo("off");
        FakeCommandSpec unknownTarget = FakeCommandSpec.named("unknown").family(TestSpecs.LIGHTING)
            .desired(before -> null).build();
        h.enqueue("lounge", unknownTarget);

        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aMatchingEventBeforeTheOutcomeMeansThereIsNothingLeftToSettle() {
        h.behaviour = (command, context) -> {
            h.report("lounge", Map.of("lighting", "on"));
            return ok();
        };
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
        assertThat(h.scheduler.pendingTasks()).isZero();
    }

    @Test
    void aMatchingEventBeforeTheOutcomeAlsoEndsAnEarlierSettlingValueOfTheFamily() {
        h.enqueue("lounge", TestSpecs.off());
        h.runNext("lounge");
        h.behaviour = (command, context) -> {
            h.report("lounge", Map.of("lighting", "on"));
            return ok();
        };
        h.enqueue("lounge", TestSpecs.on());

        h.runNext("lounge");

        assertThat(h.state("lounge").desired()).isNull();
    }

    @Test
    void aReportThatLacksTheFamilyNeverSettlesIt() {
        h.projection.settledBy((settling, reported) -> true);
        h.enqueue("lounge", TestSpecs.on());
        h.runNext("lounge");

        h.report("lounge", Map.of("other", "x"));

        assertThat(h.desired("lounge", "lighting")).isEqualTo("on");
    }

    @Test
    void aSpecThatDoesNotSayOtherwiseSettlesAfterTheLocksAreReleased() {
        assertThat(new ExplodingSpec(new AtomicBoolean()).settlesOnApply()).isFalse();
    }

    @Test
    void aSpecThatDoesNotSayOtherwiseLeavesTheSettleTimeoutToTheQueue() {
        assertThat(new ExplodingSpec(new AtomicBoolean()).settleTimeout()).isEmpty();
    }
}
