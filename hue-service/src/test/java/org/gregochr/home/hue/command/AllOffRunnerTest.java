package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.OutcomeStore;
import org.gregochr.home.platform.core.command.Sweep;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The corners of waiting for older commands that the whole-queue tests cannot reach. */
class AllOffRunnerTest {

    private static final String HOME_PATH = HueRig.groupedPath(24);

    private final CountDownLatch release = new CountDownLatch(1);
    private HueRig rig;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.running(TestPatience.SOCKET);
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    private ExecutionContext context(CommandQueues queues) {
        return context(queues.ledger());
    }

    private ExecutionContext context(CommandLedger ledger) {
        return ExecutionContext.of(null, null, rig.service.catalogue().orElseThrow().groups().get(0).resource(),
            rig.kit.clock(), rig.kit.clock().ticker(), Duration.ofSeconds(30), ledger);
    }

    /** The mocked queues' ledger, whose ramp cancels (there is no ramp on the mocked queues) complete at once. */
    private static CommandLedger withNoRamps(CommandQueues queues, Catalogue catalogue, CommandId allOff) {
        CommandLedger ledger = spy(queues.ledger());
        for (Catalogue.Group group : catalogue.groups()) {
            doReturn(CompletableFuture.completedFuture(null)).when(ledger).cancelRamp(group.resource(),
                CancelReason.ALL_OFF, allOff, OptionalLong.of(1L));
        }
        return ledger;
    }

    private AllOffRunner runner(Duration slack) {
        return new AllOffRunner(rig.client, new BridgeOutcomes(rig.health, () -> { }), slack);
    }

    @Test
    void anOlderCommandThatTheStoreNoLongerKnowsIsDoneAndNotLoggedAsRunning() throws Exception {
        rig.kit.fake().enqueueAt(HOME_PATH, FakeBridge.json(200, HueRig.OK));
        Catalogue catalogue = Fx.catalogue();
        CommandId allOff = new CommandId(UUID.randomUUID());
        CommandQueues queues = mock(CommandQueues.class);
        when(queues.ledger()).thenCallRealMethod();
        for (Catalogue.Group group : catalogue.groups()) {
            when(queues.supersedeQueued(group.resource(), HueFamilyProjection.LIGHTING, allOff))
                .thenReturn(new Sweep(0, Optional.empty()));
        }
        CommandId older = new CommandId(UUID.randomUUID());
        when(queues.supersedeQueued(Fx.ROOM_1, HueFamilyProjection.LIGHTING, allOff))
            .thenReturn(new Sweep(0, Optional.of(older)));
        when(queues.outcomes()).thenReturn(new OutcomeStore(Ticker.forClock(rig.kit.clock()), rig.scheduler,
            id -> Optional.empty()));

        try (LogCapture log = LogCapture.of(AllOffRunner.class)) {
            Outcome outcome = runner(Duration.ofSeconds(2)).run(allOff, 1L, new AllOffSpec(null),
                context(withNoRamps(queues, catalogue, allOff)), catalogue);
            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(log.everything()).noneMatch(line -> line.contains("still running"));
        }
        assertThat(rig.kit.fake().requests()).extracting(FakeBridge.Recorded::path).containsExactly(HOME_PATH);
    }

    @Test
    void aWaitThatNeverCompletesIsGivenUpOnAfterTheSlackAndLoggedAsRunning() throws Exception {
        rig.kit.fake().enqueueAt(HueRig.groupedPath(20), FakeBridge.holdUntil(release, FakeBridge.json(200,
            HueRig.OK)));
        rig.kit.fake().enqueueAt(HOME_PATH, FakeBridge.json(200, HueRig.OK));
        rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        rig.kit.fake().awaitRequestsTo(HueRig.groupedPath(20), 1);
        CommandId known = rig.enqueue(Fx.ZONE_B, new OnSpec(null));
        Duration slack = AllOffRunner.RUNNING_WAIT.negated().plusMillis(50);

        try (LogCapture log = LogCapture.of(AllOffRunner.class)) {
            Outcome outcome = runner(slack).run(known, 1L, new AllOffSpec(null), context(rig.queues),
                Fx.catalogue());
            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(log.everything()).anySatisfy(line -> assertThat(line).contains("rooms/room_1")
                .contains("still running"));
        }
    }

    @Test
    void anOlderCommandReachedAfterTheSharedDeadlineHasPassedIsLoggedWithoutWaitingForIt() throws Exception {
        rig.kit.fake().enqueueAt(HOME_PATH, FakeBridge.json(200, HueRig.OK));
        Catalogue catalogue = Fx.catalogue();
        assertThat(catalogue.groups().stream().map(Catalogue.Group::resource).toList())
            .as("the sweep reaches the room before the zone").containsSubsequence(Fx.ROOM_1, Fx.ZONE_A);
        CommandId allOff = new CommandId(UUID.randomUUID());
        CommandQueues queues = mock(CommandQueues.class);
        when(queues.ledger()).thenCallRealMethod();
        for (Catalogue.Group group : catalogue.groups()) {
            when(queues.supersedeQueued(group.resource(), HueFamilyProjection.LIGHTING, allOff))
                .thenReturn(new Sweep(0, Optional.empty()));
        }
        CommandId first = new CommandId(UUID.randomUUID());
        CommandId second = new CommandId(UUID.randomUUID());
        when(queues.supersedeQueued(Fx.ROOM_1, HueFamilyProjection.LIGHTING, allOff))
            .thenReturn(new Sweep(0, Optional.of(first)));
        when(queues.supersedeQueued(Fx.ZONE_A, HueFamilyProjection.LIGHTING, allOff))
            .thenReturn(new Sweep(0, Optional.of(second)));
        OutcomeStore store = mock(OutcomeStore.class);
        CommandStatus done = new CommandStatus(first, "on", CommandStatus.Phase.FINAL,
            new Outcome.Succeeded(false, null));
        when(store.await(first, AllOffRunner.RUNNING_WAIT)).thenAnswer(invocation -> {
            rig.kit.clock().advance(AllOffRunner.RUNNING_WAIT);
            return CompletableFuture.completedFuture(done);
        });
        when(queues.outcomes()).thenReturn(store);

        try (LogCapture log = LogCapture.of(AllOffRunner.class)) {
            Outcome outcome = runner(Duration.ofSeconds(2)).run(allOff, 1L, new AllOffSpec(null),
                context(withNoRamps(queues, catalogue, allOff)), catalogue);
            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(log.everything().stream().filter(line -> line.contains("still running")))
                .as("only the one reached after the deadline").hasSize(1).allSatisfy(line ->
                    assertThat(line).contains("zones/zone_a"));
        }
        verify(store, never()).await(second, Duration.ZERO);
    }
}
