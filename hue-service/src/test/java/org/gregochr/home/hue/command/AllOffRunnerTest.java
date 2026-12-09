package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.OutcomeStore;
import org.gregochr.home.platform.core.command.Sweep;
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
        rig = HueRig.running(Duration.ofSeconds(20));
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    private ExecutionContext context() {
        Instant now = rig.kit.clock().instant();
        return ExecutionContext.of(null, null, rig.service.catalogue().orElseThrow().groups().get(0).resource(),
            rig.kit.clock(), now.plusSeconds(30), rig.kit.clock().ticker());
    }

    private AllOffRunner runner(java.util.function.Supplier<CommandQueues> queues, Duration slack) {
        return new AllOffRunner(rig.client, new BridgeOutcomes(rig.health, () -> { }), queues, slack);
    }

    @Test
    void anOlderCommandThatTheStoreNoLongerKnowsIsDoneAndNotLoggedAsRunning() throws Exception {
        rig.kit.fake().enqueueAt(HOME_PATH, FakeBridge.json(200, HueRig.OK));
        Catalogue catalogue = Fx.catalogue();
        CommandId allOff = new CommandId(UUID.randomUUID());
        CommandQueues queues = mock(CommandQueues.class);
        for (Catalogue.Group group : catalogue.groups()) {
            when(queues.supersedeQueued(group.resource(), HueFamilyProjection.LIGHTING, allOff))
                .thenReturn(new Sweep(0, Optional.empty()));
        }
        CommandId older = new CommandId(UUID.randomUUID());
        when(queues.supersedeQueued(Fx.ROOM_1, HueFamilyProjection.LIGHTING, allOff))
            .thenReturn(new Sweep(0, Optional.of(older)));
        when(queues.outcomes()).thenReturn(new OutcomeStore(rig.kit.clock(), rig.scheduler,
            id -> Optional.empty()));

        try (LogCapture log = LogCapture.of(AllOffRunner.class)) {
            Outcome outcome = runner(() -> queues, Duration.ofSeconds(2)).run(allOff, new AllOffSpec(null),
                context(), catalogue);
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
            Outcome outcome = runner(() -> rig.queues, slack).run(known, new AllOffSpec(null), context(),
                Fx.catalogue());
            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(log.everything()).anySatisfy(line -> assertThat(line).contains("rooms/room_1")
                .contains("still running"));
        }
    }
}
