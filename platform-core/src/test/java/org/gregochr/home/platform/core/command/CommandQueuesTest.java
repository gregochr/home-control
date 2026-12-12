package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;
import static org.gregochr.home.platform.core.testing.TestPatience.PATIENCE;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

class CommandQueuesTest {

    private final QueueHarness h = new QueueHarness("lounge");
    private final ResourceId lounge = QueueHarness.room("lounge");

    private ProblemType rejection(Runnable action) {
        Throwable thrown = catchThrowable(action::run);
        assertThat(thrown).isInstanceOf(CommandRejectedException.class);
        return ((CommandRejectedException) thrown).problem().type();
    }

    private void assertQueued(CommandId id, String command) {
        CommandStatus status = h.queues.status(id).orElseThrow();
        assertThat(status.commandId()).isEqualTo(id);
        assertThat(status.command()).isEqualTo(command);
        assertThat(status.phase()).isEqualTo(CommandStatus.Phase.QUEUED);
    }

    @Test
    void anUnknownResourceIsRejectedAs404AndNoQueueIsCreatedOnDemand() {
        ResourceId nowhere = QueueHarness.room("nowhere");
        long seqBefore = h.store.seq();

        assertThat(rejection(() -> h.queues.enqueue(nowhere, TestSpecs.on(), "c")))
            .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rejection(() -> h.queues.enqueue(nowhere, TestSpecs.on(), "c")))
            .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(h.queues.queueFor(nowhere)).isEmpty();
        assertThat(h.store.seq()).isEqualTo(seqBefore);
    }

    @Test
    void aDeviceKnownToBeOfflineIsRejectedAs503WithNothingQueued() {
        h.offline.add(lounge);

        assertThat(rejection(() -> h.enqueue("lounge", TestSpecs.on()))).isEqualTo(ProblemType.DEVICE_OFFLINE);

        assertThat(h.state("lounge").pendingCommandId()).isNull();
        h.offline.clear();
        assertQueued(h.enqueue("lounge", TestSpecs.on()), "on");
    }

    @Test
    void theAvailabilityCheckSeesTheCachedState() {
        AtomicReference<ResourceState> seen = new AtomicReference<>();
        h.availability = (resource, cached) -> {
            seen.set(cached);
            return false;
        };
        h.report("lounge", Map.of("lighting", "on"));

        h.enqueue("lounge", TestSpecs.on());

        assertThat(seen.get().reported()).isEqualTo(Map.of("lighting", "on"));
    }

    @Test
    void aFullQueueIsRejectedAs429() {
        for (int i = 0; i < 16; i++) {
            h.enqueue("lounge", TestSpecs.plain("p" + i));
        }

        assertThat(rejection(() -> h.enqueue("lounge", TestSpecs.plain("one-too-many"))))
            .isEqualTo(ProblemType.QUEUE_FULL);

        h.runNext("lounge");
        assertQueued(h.enqueue("lounge", TestSpecs.plain("fits-now")), "fits-now");
    }

    @Test
    void aSpecThatReadsAtRunTimeButDoesNotDependOnItsFamilyIsRefused() {
        FakeCommandSpec broken = FakeCommandSpec.named("broken").family(TestSpecs.LIGHTING).readsAtRunTime().build();

        assertThatIllegalStateException().isThrownBy(() -> h.enqueue("lounge", broken))
            .withMessageContaining("depend on its own family");
        assertThat(h.state("lounge").pendingCommandId()).isNull();
    }

    @Test
    void aSpecWithNoFamilyMustReturnItsArgumentFromDesired() {
        FakeCommandSpec broken = FakeCommandSpec.named("broken").desired(before -> "x").build();

        assertThatIllegalStateException().isThrownBy(() -> h.enqueue("lounge", broken))
            .withMessageContaining("desired() must return its argument");
    }

    @Test
    void validSpecsPassTheInvariants() {
        assertQueued(h.enqueue("lounge", TestSpecs.toggle()), "toggle");
        assertQueued(h.enqueue("lounge", TestSpecs.favourite()), "favourite");
        assertQueued(h.enqueue("lounge", TestSpecs.playpause()), "playpause");
        FakeCommandSpec readsNoFamily = FakeCommandSpec.named("reads").readsAtRunTime().build();
        assertQueued(h.enqueue("lounge", readsNoFamily), "reads");
    }

    @Test
    void aNullSpecIsRefused() {
        assertThatThrownBy(() -> h.queues.enqueue(lounge, null, "c")).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aResourceIsRegisteredOnceEvenAfterStart() {
        assertThatIllegalStateException().isThrownBy(() -> h.queues.register(lounge))
            .withMessageContaining("already registered");
        h.queues.start();
        assertThatIllegalStateException().isThrownBy(() -> h.queues.register(lounge))
            .withMessageContaining("already registered");
        assertThatIllegalStateException().isThrownBy(h.queues::start).withMessageContaining("already started");
        h.queues.shutdown(Duration.ofSeconds(1));
    }

    @Test
    void reportsAndClearsForAnUnregisteredResourceAreProgrammingErrors() {
        ResourceId nowhere = QueueHarness.room("nowhere");

        assertThatIllegalArgumentException().isThrownBy(() -> h.queues.updateReported(nowhere, "x"))
            .withMessageContaining("hue:rooms/nowhere");
        assertThatIllegalArgumentException().isThrownBy(() -> h.queues.clearSettling(nowhere));
        assertThatIllegalArgumentException().isThrownBy(() -> h.queues.clearSettling(nowhere, Set.of()));
    }

    @Test
    void clearingTheSettlingOfNullFamiliesIsRefusedNotTakenForEveryFamily() {
        h.enqueue("lounge", TestSpecs.setVolume(30));
        h.runNext("lounge");

        assertThatThrownBy(() -> h.queues.clearSettling(QueueHarness.room("lounge"), null))
            .isInstanceOf(NullPointerException.class).hasMessage("families");

        assertThat(h.desired("lounge", "volume")).isNotNull();
    }

    @Test
    void statusReportsQueuedRunningAndFinalCommandsAndNothingForUnknownOnes() {
        AtomicReference<CommandStatus> during = new AtomicReference<>();
        CommandId[] id = new CommandId[1];
        h.behaviour = (command, context) -> {
            during.set(h.queues.status(id[0]).orElseThrow());
            return new Outcome.Succeeded(false, null);
        };
        id[0] = h.enqueue("lounge", TestSpecs.on());
        assertThat(h.queues.status(id[0]).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
        assertThat(h.queues.status(id[0]).orElseThrow().command()).isEqualTo("on");

        h.runNext("lounge");

        assertThat(during.get().phase()).isEqualTo(CommandStatus.Phase.RUNNING);
        assertThat(during.get().command()).isEqualTo("on");
        assertThat(h.queues.status(id[0]).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.FINAL);
        assertThat(h.queues.status(new CommandId(new java.util.UUID(1, 1)))).isEmpty();
        assertThat(h.queues.outcomes().find(id[0])).isPresent();
    }

    @Test
    void theAvailabilityCheckIsNotCalledUnderTheQueueLock() throws InterruptedException {
        h.enqueue("lounge", TestSpecs.on());
        CountDownLatch inPlanner = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FakeCommandSpec holdsTheLock = FakeCommandSpec.named("holder").family(TestSpecs.LIGHTING).covers(earlier -> {
            inPlanner.countDown();
            awaitQuietly(release);
            return false;
        }).build();
        AtomicInteger checks = new AtomicInteger();
        h.availability = (resource, cached) -> {
            checks.incrementAndGet();
            return false;
        };

        CompletableFuture<CommandId> holder = CompletableFuture.supplyAsync(() -> h.enqueue("lounge", holdsTheLock));
        assertThat(inPlanner.await(PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        assertThat(checks).hasValue(1);

        CompletableFuture<CommandId> second = CompletableFuture.supplyAsync(
            () -> h.enqueue("lounge", TestSpecs.plain("second")));

        await().atMost(PATIENCE).untilAsserted(() -> assertThat(checks).hasValue(2));
        assertThat(second).isNotDone();
        assertThat(holder).isNotDone();

        release.countDown();
        assertQueued(second.orTimeout(PATIENCE.toSeconds(), TimeUnit.SECONDS).join(), "second");
        assertQueued(holder.orTimeout(PATIENCE.toSeconds(), TimeUnit.SECONDS).join(), "holder");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
