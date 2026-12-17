package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The starter running, shutdown with a ramp resolving, and the events a ramp's every ending produces. */
class RampStarterTest {

    private final CountDownLatch starterEntered = new CountDownLatch(1);
    private final CountDownLatch starterRelease = new CountDownLatch(1);
    private final CountDownLatch lockEntered = new CountDownLatch(1);
    private final CountDownLatch lockRelease = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private RampRig rig;
    private ResourceId lounge;
    private ResourceQueue queue;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
        queue = rig.h.queues.requireQueue(lounge);
    }

    @AfterEach
    void letGo() {
        starterRelease.countDown();
        lockRelease.countDown();
        threads.shutdownNow();
    }

    private RampSpec dusk(String key) {
        return rig.spec(key, RampRig.plan(RampRig.GLIDING, 80, 20, 60_000));
    }

    private static void parkOn(CountDownLatch latch) {
        try {
            latch.await(PATIENCE.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Posts a ramp and runs its starter on another thread, parked inside the starter until released. */
    private CommandId parkedStarter() throws InterruptedException {
        rig.rampExecutor = (command, context) -> {
            starterEntered.countDown();
            parkOn(starterRelease);
            return new Outcome.Ongoing(((RampSpec) command.spec()).startedBy(context, false));
        };
        CommandId id = rig.h.enqueue("lounge", dusk("dusk"));
        threads.submit(() -> rig.h.runNext("lounge"));
        assertThat(starterEntered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        return id;
    }

    private CompletableFuture<Boolean> holdTheLock() throws InterruptedException {
        CompletableFuture<Boolean> holder = CompletableFuture.supplyAsync(() -> queue.underLock(() -> {
            lockEntered.countDown();
            parkOn(lockRelease);
            return Boolean.TRUE;
        }), threads);
        assertThat(lockEntered.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        return holder;
    }

    @Test
    void aStarterThatThrowsEndsTheRampFailedInternallyLeavesNoSlotAndWakesTheWaiter() {
        rig.rampExecutor = (command, context) -> {
            throw new IllegalStateException("the starter broke");
        };
        CommandId id = rig.h.enqueue("lounge", dusk("dusk"));
        CompletableFuture<OutcomeStore.Started> waiter = rig.h.queues.outcomes()
            .awaitStarted(id, Duration.ofSeconds(30));

        rig.h.runNext("lounge");

        OutcomeStore.Started answer = Bounded.result(waiter);
        assertThat(answer.installed()).isFalse();
        assertThat(answer.status().phase()).isEqualTo(CommandStatus.Phase.FINAL);
        assertThat(rig.h.outcome(id)).isEqualTo(Outcomes.failedInternally());
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
        assertThat(rig.runner.tracking()).isZero();
    }

    @Test
    void shutdownWhileTheStarterRunsAndTheQueueLockIsHeldSettlesTheRampOnceAndNeverInstallsIt() throws Exception {
        CommandId id = parkedStarter();
        CompletableFuture<Boolean> holder = holdTheLock();

        rig.h.queues.shutdown(Duration.ZERO);
        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);

        starterRelease.countDown();
        lockRelease.countDown();
        Bounded.result(holder);
        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.state("lounge").ramp()).isNull();
    }

    @Test
    void aCommandOfTheRampsFamilyAcceptedWhileTheStarterRunsCancelsTheRampOverriddenAndItNeverInstalls()
            throws Exception {
        CommandId id = parkedStarter();
        CommandId by = rig.h.enqueue("lounge", FakeCommandSpec.named("off").family(RampRig.LIGHTING).build());

        starterRelease.countDown();
        await().atMost(PATIENCE).untilAsserted(() ->
            assertThat(rig.h.queues.status(id).orElseThrow().terminal()).isTrue());

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.OVERRIDDEN, by));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.points).isEmpty();
    }

    @Test
    void aLedgerCancelWhileTheStarterRunsEndsTheRampCancelledAndItNeverInstalls() throws Exception {
        CommandId id = parkedStarter();

        rig.h.queues.ledger().cancelRamp(lounge, CancelReason.PAUSED, null, OptionalLong.empty());
        starterRelease.countDown();
        await().atMost(PATIENCE).untilAsserted(() ->
            assertThat(rig.h.queues.status(id).orElseThrow().terminal()).isTrue());

        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.PAUSED, null));
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.runner.tracking()).isZero();
    }

    @Test
    void stopSetsTheStoppedFlagBeforeItClearsAnySlot() throws Exception {
        CommandId id = rig.install("lounge", dusk("dusk"));
        CompletableFuture<Boolean> holder = holdTheLock();
        CompletableFuture<Void> stopping = CompletableFuture.runAsync(rig.runner::stop, threads);

        await().atMost(PATIENCE).until(rig.runner::stopped);
        assertThat(rig.ramp("lounge")).as("the slot is still there while the flag is already set").isPresent();
        assertThat(rig.h.queues.status(id).orElseThrow().terminal()).isFalse();

        lockRelease.countDown();
        Bounded.result(holder);
        Bounded.result(stopping);
        assertThat(rig.ramp("lounge")).isEmpty();
        assertThat(rig.h.outcome(id)).isInstanceOf(Outcome.Abandoned.class);
    }

    @Test
    void theStuckLockFallbackCountsTheRampOutOnceWhetherOrNotTheHolderResumes() throws Exception {
        rig.install("lounge", dusk("dusk"));
        assertThat(rig.h.queues.rampLink().count()).isEqualTo(1);
        CompletableFuture<Boolean> holder = holdTheLock();

        rig.h.queues.shutdown(Duration.ZERO);
        assertThat(rig.h.queues.rampLink().count()).as("the fallback counted it out").isZero();
        assertThat(rig.h.queues.rampLink().anyRamp()).isFalse();

        lockRelease.countDown();
        Bounded.result(holder);
        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(rig.h.queues.rampLink().count()).as("and the resumed holder did not count it out again").isZero();
    }

    @Test
    void aHoldQueuedByADeleteIsDroppedAtShutdownAndTheRampEndsCancelledDeleted() {
        CommandId id = rig.install("lounge", dusk("dusk"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.pointBehaviour = point -> {
            long now = rig.h.deps.ticker().getAsLong();
            return new Outcome.Succeeded(false, new PointApplied(80, null, false,
                now + Duration.ofSeconds(10).toNanos()));
        };
        rig.tick("lounge");

        RampCommands.Cancellation answer = RampCommands.cancel(rig.h.queues, lounge, null);
        assertThat(answer).isInstanceOf(RampCommands.Cancellation.Cancelled.class);
        assertThat(queue.lane().noPoints()).as("the hold is waiting").isFalse();
        rig.h.queues.shutdown(Duration.ZERO);

        assertThat(rig.points).extracting(RampPoint::kind).doesNotContain(RampPoint.Kind.HOLD);
        assertThat(queue.lane().noPoints()).isTrue();
        assertThat(rig.h.outcome(id)).isEqualTo(new Outcome.Cancelled(CancelReason.DELETED, null));
    }

    private int eventsOf(RecordingSubscriber sink, CommandId id, CommandEventStatus status) {
        rig.h.store.publishOccurrence(lounge, Map.of("marker", true));
        await().atMost(PATIENCE).until(() -> sink.events().stream()
            .anyMatch(event -> event.type() == EventType.OCCURRENCE));
        return (int) sink.events().stream().filter(event -> event.type() == EventType.COMMAND)
            .map(event -> (CommandEventData) event.data())
            .filter(data -> data.commandId().equals(id.toString()) && data.status() == status).count();
    }

    private void endsOnce(Consumer<RampRig> trigger, CommandEventStatus status) {
        CommandId id = rig.install("lounge", dusk("dusk"));
        rig.pacer.next = view -> Optional.of(view.startTick());
        rig.tick("lounge");

        trigger.accept(rig);

        // Subscribed only now, replaying the whole ring from seq 0: a trigger may step the manual clock, and a
        // subscriber already receiving would see a delivery in flight "blocked" for minutes and close itself.
        RecordingSubscriber sink = new RecordingSubscriber();
        rig.h.store.subscribe(QueueHarness.EPOCH + "-0", sink);

        assertThat(rig.ramp("lounge").map(RampView::id)).as("the ramp is over").isNotEqualTo(Optional.of(id));
        assertThat(eventsOf(sink, id, status)).as("one event for its end").isEqualTo(1);
        assertThat(sink.events().stream().filter(event -> event.type() == EventType.COMMAND)
            .map(event -> (CommandEventData) event.data())
            .filter(data -> data.commandId().equals(id.toString())).count()).as("and no other").isEqualTo(1);
    }

    @Test
    void overriddenEndsOnce() {
        endsOnce(r -> r.h.enqueue("lounge", FakeCommandSpec.named("off").family(RampRig.LIGHTING).build()),
            CommandEventStatus.CANCELLED);
    }

    @Test
    void replacedEndsOnce() {
        endsOnce(r -> r.install("lounge", dusk("newer")), CommandEventStatus.CANCELLED);
    }

    @Test
    void deletedEndsOnce() {
        endsOnce(r -> RampCommands.cancel(r.h.queues, lounge, null), CommandEventStatus.CANCELLED);
    }

    @Test
    void externalChangeEndsOnce() {
        endsOnce(r -> {
            r.watch.watched = new WatchResult.Cancel(CancelReason.EXTERNAL_CHANGE);
            r.h.report("lounge", Map.of("online", true));
        }, CommandEventStatus.CANCELLED);
    }

    @Test
    void deviceOfflineEndsOnce() {
        endsOnce(r -> {
            r.h.offline.add(lounge);
            r.advance(Duration.ofMinutes(3));
            r.runner.wake();
        }, CommandEventStatus.CANCELLED);
    }

    @Test
    void goneEndsOnce() {
        endsOnce(r -> {
            r.h.store.update(lounge, state -> state.withReported(GoneState.of("lounge")));
            r.runner.wake();
        }, CommandEventStatus.CANCELLED);
    }

    @Test
    void pausedEndsOnce() {
        endsOnce(r -> r.h.queues.ledger().cancelRamp(lounge, CancelReason.PAUSED, null, OptionalLong.empty()),
            CommandEventStatus.CANCELLED);
    }

    @Test
    void abandonedEndsOnce() {
        endsOnce(r -> r.h.queues.shutdown(Duration.ZERO), CommandEventStatus.ABANDONED);
    }

    @Test
    void aSecondDeleteOfTheSameRampEmitsNoSecondEvent() {
        RecordingSubscriber sink = new RecordingSubscriber();
        rig.h.store.subscribe(null, sink);
        CommandId id = rig.install("lounge", dusk("dusk"));
        RampCommands.cancel(rig.h.queues, lounge, null);
        AtomicReference<RampCommands.Cancellation> second = new AtomicReference<>();

        second.set(RampCommands.cancel(rig.h.queues, lounge, null));

        assertThat(second.get()).isInstanceOf(RampCommands.Cancellation.NoRamp.class);
        assertThat(eventsOf(sink, id, CommandEventStatus.CANCELLED)).isEqualTo(1);
    }
}
