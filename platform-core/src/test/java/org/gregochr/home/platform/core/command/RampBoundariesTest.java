package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Exact edges of the runner's limits, ticks across a wrap of the monotonic clock, and views that stay as read. */
class RampBoundariesTest {

    private static final long SECOND = Duration.ofSeconds(1).toNanos();
    private static final String RAMPS = "ramps";

    private RampRig rig;
    private ResourceId lounge;
    private ResourceId kitchen;
    private ResourceId bedroom;
    private ResourceQueue queue;
    private ManualTicker ticker;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen", "bedroom");
        lounge = QueueHarness.room("lounge");
        kitchen = QueueHarness.room("kitchen");
        bedroom = QueueHarness.room("bedroom");
        queue = rig.h.queues.requireQueue(lounge);
    }

    /** Gives the queues a monotonic ticker of their own, which only the test moves. */
    private void separateTicker() {
        ticker = new ManualTicker();
        rig.h.clock.tickWith(ticker);
    }

    private RampSpec dusk(Set<ResourceId> members) {
        return new RampSpec("dusk", "dusk-body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), false, members,
            List.of());
    }

    private static FakeCommandSpec bump() {
        return FakeCommandSpec.named("bump").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Rebase(applied -> (Integer) applied)).build();
    }

    private boolean healthy(String check) {
        return rig.h.liveness.evaluate().checks().get(check).healthy();
    }

    @Test
    void theStopsLockWaitsShareOneBudgetMeasuredOnTheShutdownTicker() {
        ManualTicker shutdownTicker = new ManualTicker();
        RampRig timed = new RampRig(shutdownTicker, "lounge");
        Deadline budget = timed.h.queues.abortDeadline();
        assertThat(budget.remainingNanos()).isEqualTo(CommandQueues.ABORT_BUDGET.toNanos());

        shutdownTicker.advance(CommandQueues.ABORT_BUDGET.minusNanos(1));
        assertThat(budget.remainingNanos()).as("just before the budget is spent").isEqualTo(1);
        shutdownTicker.advance(Duration.ofNanos(1));
        assertThat(budget.remainingNanos()).as("spent").isZero();
    }

    @Test
    void aRampViewReadBeforeARebaseKeepsItsPlanAndItsBases() {
        rig.install("lounge", dusk(Set.of(kitchen)));
        RampView before = rig.ramp("lounge").orElseThrow();
        double from = before.plan().fromUnits();
        long base = before.base(kitchen);

        rig.h.queues.rampLink().rebaseRamp(lounge, before.id(), kitchen, 150, null,
            rig.h.queues.rampLink().nextSettleStamp());
        rig.h.queues.ledger().markRebase(lounge, before.id(), kitchen, new CommandId(new java.util.UUID(1, 1)));

        assertThat(before.plan().fromUnits()).isEqualTo(from);
        assertThat(before.base(kitchen)).isEqualTo(base);
        assertThat(before.marks()).isEmpty();
        RampView after = rig.ramp("lounge").orElseThrow();
        assertThat(after.plan().fromUnits()).isEqualTo(150.0);
        assertThat(after.marks()).hasSize(1);
    }

    @Test
    void aNudgeOnOneMemberRaisesThatMembersBaseToItsExactSequenceAndTheOthersStayAtTheRampsOwn() {
        rig.install("lounge", dusk(Set.of(kitchen, bedroom)));
        long own = rig.ramp("lounge").orElseThrow().sequence();
        rig.other = (command, context) -> new Outcome.Succeeded(false, 140);

        CommandId first = rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");
        RampView afterKitchen = rig.ramp("lounge").orElseThrow();
        assertThat(afterKitchen.base(kitchen)).isEqualTo(rig.h.queues.sequenceOf(first).orElseThrow());
        assertThat(afterKitchen.base(bedroom)).isEqualTo(own);
        assertThat(afterKitchen.base(lounge)).isEqualTo(own);

        CommandId second = rig.h.enqueue("bedroom", bump());
        rig.h.runNext("bedroom");

        RampView afterBedroom = rig.ramp("lounge").orElseThrow();
        assertThat(afterBedroom.base(bedroom)).isEqualTo(rig.h.queues.sequenceOf(second).orElseThrow());
        assertThat(afterBedroom.base(kitchen)).as("unchanged by the second member's nudge")
            .isEqualTo(rig.h.queues.sequenceOf(first).orElseThrow());
        assertThat(afterBedroom.base(lounge)).isEqualTo(own);
    }

    @Test
    void aRampIsMarkedAndWatchedInTheWindowBetweenItsInstallAndTheRunnersTrackOfIt() {
        CommandId id = rig.install("lounge", dusk(Set.of(kitchen)));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.tick("lounge");
        rig.runner.forget(id);
        assertThat(rig.runner.tracking()).as("the runner has not caught up").isZero();
        AtomicReference<Set<CommandId>> marks = new AtomicReference<>();
        rig.other = (command, context) -> {
            marks.set(rig.ramp("lounge").orElseThrow().marks().keySet());
            return new Outcome.Succeeded(false, 140);
        };

        assertThat(rig.h.queues.rampLink().anyRamp()).isTrue();
        assertThat(rig.h.queues.rampLink().covering(kitchen)).extracting(RampView::id).containsExactly(id);
        rig.watch.watched = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);
        rig.h.report("lounge", Map.of("online", true));
        assertThat(rig.watch.reportsWatched).as("the watch judged a report in the window").isNotEmpty();
        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.EXTERNAL_CHANGE, null));
    }

    @Test
    void aMemberNudgeIsMarkedInTheWindowBetweenInstallAndTrack() {
        CommandId id = rig.install("lounge", dusk(Set.of(kitchen)));
        rig.runner.forget(id);
        AtomicReference<Set<CommandId>> marks = new AtomicReference<>();
        rig.other = (command, context) -> {
            marks.set(rig.ramp("lounge").orElseThrow().marks().keySet());
            return new Outcome.Succeeded(false, 140);
        };

        CommandId nudge = rig.h.enqueue("kitchen", bump());
        rig.h.runNext("kitchen");

        assertThat(marks.get()).containsExactly(nudge);
        assertThat(rig.ramp("lounge").orElseThrow().plan().fromUnits()).isEqualTo(140.0);
    }

    @Test
    void aPointThatCannotStartClearsThePointInFlightAndRecordsNoOutcome() {
        rig.install("lounge", dusk(Set.of()));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.runner.wake();
        assertThat(rig.ramp("lounge").orElseThrow().pointInFlight()).isTrue();
        RampPoint point = (RampPoint) queue.underLock(() -> queue.lane().points()).getFirst().spec();

        queue.underLock(() -> {
            queue.lane().startFailed(point);
            return Boolean.TRUE;
        });

        assertThat(rig.ramp("lounge").orElseThrow().pointInFlight()).isFalse();
        assertThat(rig.h.queues.outcomes().recent(null, null, 50)).isEmpty();
    }

    @Test
    void theRunnerIsLateOnlyAtThirtySecondsOfSilenceNotBefore() {
        separateTicker();
        rig.install("lounge", dusk(Set.of()));

        ticker.advance(Duration.ofSeconds(30).minusNanos(1));
        assertThat(healthy(RAMPS)).isTrue();
        ticker.advance(Duration.ofNanos(1));

        assertThat(healthy(RAMPS)).isFalse();
    }

    @Test
    void aRampWhoseDeviceIsOfflineEndsOnlyBeyondTheEndPlusItsGraceNotAtIt() {
        separateTicker();
        CommandId id = rig.install("lounge", dusk(Set.of()));
        long endTick = rig.ramp("lounge").orElseThrow().endTick();
        rig.h.offline.add(lounge);
        rig.pacer.next = view -> Optional.empty();

        ticker.advance(Duration.ofNanos(endTick - ticker.getAsLong() + 60 * SECOND));
        rig.runner.wake();
        assertThat(rig.ramp("lounge")).as("at the limit it still waits").isPresent();
        ticker.advance(Duration.ofNanos(1));
        rig.runner.wake();

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DEVICE_OFFLINE, null));
    }

    @Test
    void aMarkIsLiveAtItsLimitAndExpiredOneNanosecondAfter() {
        separateTicker();
        rig.install("lounge", dusk(Set.of(kitchen)));
        long markedAt = ticker.getAsLong();
        rig.h.queues.ledger().markRebase(lounge, rig.ramp("lounge").orElseThrow().id(), kitchen,
            new CommandId(new java.util.UUID(2, 2)));
        RampView view = rig.ramp("lounge").orElseThrow();
        long limit = 90 * SECOND;

        assertThat(view.liveMark(kitchen, markedAt + limit, limit)).isTrue();
        assertThat(view.liveMark(kitchen, markedAt + limit + 1, limit)).isFalse();
        assertThat(view.liveMark(bedroom, markedAt, limit)).as("another member").isFalse();
    }

    private boolean deleteHoldsWithTheLastCallLandingAfter(long landsAfterNanos) {
        RampRig fresh = new RampRig("lounge");
        ManualTicker own = new ManualTicker();
        fresh.h.clock.tickWith(own);
        fresh.install("lounge", fresh.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        fresh.pacer.next = view -> Optional.of(view.startTick());
        fresh.pointBehaviour = point -> new Outcome.Succeeded(false,
            new PointApplied(80, null, false, own.getAsLong() + landsAfterNanos));
        fresh.tick("lounge");

        RampCommands.cancel(fresh.h.queues, lounge, null);

        return !fresh.h.queues.requireQueue(lounge).lane().noPoints();
    }

    @Test
    void aDeleteHoldsAGlidingDeviceOnlyWhenMoreThanTwoSecondsOfTheLastCallAreLeft() {
        assertThat(deleteHoldsWithTheLastCallLandingAfter(2 * SECOND - 1)).as("just below").isFalse();
        assertThat(deleteHoldsWithTheLastCallLandingAfter(2 * SECOND)).as("at the margin").isFalse();
        assertThat(deleteHoldsWithTheLastCallLandingAfter(2 * SECOND + 1)).as("just above").isTrue();
    }

    /** The ticker starts 30 s short of the largest value, so the ramp runs across the wrap to negative ticks. */
    private void tickerNearTheWrap() {
        ticker = new ManualTicker(Long.MAX_VALUE - 30 * SECOND);
        rig.h.clock.tickWith(ticker);
    }

    @Test
    void aPointIsDueAtItsTickAcrossAWrapOfTheMonotonicClock() {
        tickerNearTheWrap();
        rig.install("lounge", dusk(Set.of()));
        rig.pacer.next = view -> Optional.of(view.startTick() + 40 * SECOND);

        ticker.advance(Duration.ofMillis(39_900));
        rig.runner.wake();
        assertThat(queue.headWaitingSince()).as("not yet, though the tick is now negative").isEmpty();
        ticker.advance(Duration.ofMillis(200));
        rig.runner.wake();

        assertThat(queue.headWaitingSince()).isPresent();
    }

    @Test
    void theHeadOfAQueueIsTheOlderOfACommandAndAPointAcrossAWrap() {
        tickerNearTheWrap();
        rig.install("lounge", dusk(Set.of()));
        rig.pacer.next = view -> Optional.of(view.startTick() + 40 * SECOND);
        rig.h.enqueue("lounge", FakeCommandSpec.named("later").family("volume").build());
        long commandTick = queue.headWaitingSince().orElseThrow();

        ticker.advance(Duration.ofSeconds(41));
        rig.runner.wake();

        assertThat(queue.underLock(() -> queue.lane().points())).hasSize(1);
        assertThat(queue.headWaitingSince()).as("the command is older though its tick is larger")
            .hasValue(commandTick);
    }

    @Test
    void aRunningPointIsNoCommandToTheViewsTheSettlerOrTheShutdownDrop() {
        rig.install("lounge", dusk(Set.of()));
        rig.pacer.next = view -> Optional.of(view.startTick());
        RecordingSubscriber sink = new RecordingSubscriber();
        rig.h.store.subscribe(null, sink);
        rig.runner.wake();
        CommandId pointId = queue.underLock(() -> queue.lane().points()).getFirst().id();
        AtomicBoolean unknownToStatus = new AtomicBoolean();
        AtomicBoolean unknownToSequence = new AtomicBoolean();
        AtomicBoolean unlisted = new AtomicBoolean();
        rig.pointBehaviour = point -> {
            unknownToStatus.set(rig.h.queues.status(pointId).isEmpty());
            unknownToSequence.set(rig.h.queues.sequenceOf(pointId).isEmpty());
            unlisted.set(queue.pendingCommands().isEmpty());
            rig.h.queues.shutdown(Duration.ZERO);
            return rig.landed(point);
        };

        rig.h.runNext("lounge");

        assertThat(unknownToStatus).isTrue();
        assertThat(unknownToSequence).isTrue();
        assertThat(unlisted).isTrue();
        assertThat(rig.h.queues.outcomes().find(pointId)).isEmpty();
        rig.h.store.publishOccurrence(lounge, Map.of("marker", true));
        org.awaitility.Awaitility.await().atMost(org.gregochr.home.platform.core.testing.TestPatience.PATIENCE)
            .until(() -> sink.events().stream()
                .anyMatch(event -> event.type() == org.gregochr.home.platform.core.state.EventType.OCCURRENCE));
        assertThat(sink.events().stream().filter(event ->
            event.type() == org.gregochr.home.platform.core.state.EventType.COMMAND)
            .map(event -> ((org.gregochr.home.platform.core.state.CommandEventData) event.data()).commandId()))
            .doesNotContain(pointId.toString());
    }
}
