package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.bridge.LogCapture;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * All-off against the fake bridge: it sweeps the lighting commands queued on every group, waits (within one 10 s
 * deadline) for the one already running, makes a single PUT on the home group, and clears every group's settling.
 */
class AllOffTest {

    private static final String HOME_PATH = HueRig.groupedPath(24);

    private HueRig rig;
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.running(TestPatience.SOCKET);
    }

    @AfterEach
    void stop() {
        release.countDown();
        rig.close();
    }

    private List<FakeBridge.Recorded> puts() {
        return rig.kit.fake().requests();
    }

    @Test
    void allOffIsOnePutOnTheHomeGroupedLightWithTheTransition() throws Exception {
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
        CommandId id = rig.enqueue(HueKinds.HOME, new AllOffSpec(2000));
        assertThat(rig.outcome(id)).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(puts()).hasSize(1);
        assertThat(puts().get(0).method()).isEqualTo("PUT");
        assertThat(puts().get(0).path()).isEqualTo(HOME_PATH);
        assertThat(puts().get(0).body()).isEqualTo("{\"on\":{\"on\":false},\"dynamics\":{\"duration\":2000}}");
    }

    @Test
    void aSuccessClearsTheSettlingValueOfEveryRoomAndZone() throws Exception {
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK));
        assertThat(rig.outcome(rig.enqueue(Fx.ZONE_C, new OffSpec(null)))).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.store.get(Fx.ZONE_C).desired()).containsEntry("lighting", Lighting.ofOn(false));

        assertThat(rig.outcome(rig.enqueue(HueKinds.HOME, new AllOffSpec(null)))).isInstanceOf(
            Outcome.Succeeded.class);

        assertThat(rig.store.get(Fx.ZONE_C).desired()).isNull();
    }

    @Test
    void theHomesOwnDesiredStateSettlesOnceTheCacheShowsTheHomeOff() throws Exception {
        rig.service.cacheChanged(Fx.changed(homeIs(true)));
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK));
        assertThat(rig.outcome(rig.enqueue(HueKinds.HOME, new AllOffSpec(null)))).isInstanceOf(
            Outcome.Succeeded.class);
        assertThat(rig.store.get(HueKinds.HOME).desired()).as("the bridge still says on")
            .containsEntry("all-off", Lighting.ofOn(false));

        rig.service.cacheChanged(Fx.changed(homeIs(false)));

        assertThat(rig.store.get(HueKinds.HOME).desired()).isNull();
    }

    private static java.util.function.Consumer<tools.jackson.databind.node.ArrayNode> homeIs(boolean on) {
        return data -> ((tools.jackson.databind.node.ObjectNode) Fx.find(data, 24).path("on")).put("on", on);
    }

    @Test
    void aFailureClearsNothing() throws Exception {
        rig.kit.fake().enqueue(FakeBridge.json(200, HueRig.OK), FakeBridge.json(400, HueRig.OK));
        rig.outcome(rig.enqueue(Fx.ZONE_C, new OffSpec(null)));
        assertThat(rig.outcome(rig.enqueue(HueKinds.HOME, new AllOffSpec(null)))).isInstanceOf(Outcome.Failed.class);
        assertThat(rig.store.get(Fx.ZONE_C).desired()).containsEntry("lighting", Lighting.ofOn(false));
    }

    @Test
    void aBridgeWithNoHomeGroupedLightIsADeviceErrorAndNoCall() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(24)));
        Outcome outcome = rig.outcome(rig.enqueue(HueKinds.HOME, new AllOffSpec(null)));
        assertThat(((Outcome.Failed) outcome).problem().type()).isEqualTo(ProblemType.DEVICE_ERROR);
        assertThat(puts()).isEmpty();
    }

    @Test
    void anAllOffOnABridgeWithNothingOnItIsADeviceError() throws Exception {
        HueRig empty = HueRig.running(Duration.ofSeconds(5));
        try {
            empty.service.cacheChanged(org.gregochr.home.hue.bridge.CacheView.empty());
            Outcome outcome = empty.outcome(empty.enqueue(HueKinds.HOME, new AllOffSpec(null)));
            assertThat(((Outcome.Failed) outcome).problem().type()).isEqualTo(ProblemType.DEVICE_ERROR);
        } finally {
            empty.close();
        }
    }

    @Test
    void itSweepsWhatIsQueuedBehindARunningCommandAndWaitsForTheRunningOneBeforeItsOwnPut() throws Exception {
        rig.kit.fake().enqueueAt(HueRig.groupedPath(20), FakeBridge.holdUntil(release, FakeBridge.json(200,
            HueRig.OK)));
        rig.kit.fake().enqueueAt(HOME_PATH, FakeBridge.json(200, HueRig.OK));
        CommandId running = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        rig.kit.fake().awaitRequestsTo(HueRig.groupedPath(20), 1);
        CommandId queued = rig.enqueue(Fx.ROOM_1, new LightSpec(null, 30.0, null, null));

        int before = rig.scheduler.pendingTasks();
        try (LogCapture log = LogCapture.of(AllOffRunner.class)) {
            CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
            rig.scheduler.awaitPendingAbove(before);
            assertThat(rig.status(queued)).as("swept before all-off waits for the running one")
                .isEqualTo(new Outcome.Superseded(allOff));
            assertThat(puts()).as("all-off has not sent its own PUT while the older command runs").hasSize(1);

            release.countDown();
            assertThat(rig.outcome(running)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.outcome(allOff)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(log.everything()).as("the older command finished inside the wait")
                .noneMatch(line -> line.contains("still running"));
        }
        assertThat(puts()).extracting(FakeBridge.Recorded::path).containsExactly(HueRig.groupedPath(20), HOME_PATH);
    }

    @Test
    void aCommandStillRunningAtTheSharedTenSecondDeadlineIsLoggedAndAllOffGoesOn() throws Exception {
        rig.kit.fake().enqueueAt(HueRig.groupedPath(20), FakeBridge.holdUntil(release, FakeBridge.json(200,
            HueRig.OK)));
        rig.kit.fake().enqueueAt(HOME_PATH, FakeBridge.json(200, HueRig.OK));
        CommandId running = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        rig.kit.fake().awaitRequestsTo(HueRig.groupedPath(20), 1);
        int before = rig.scheduler.pendingTasks();

        try (LogCapture log = LogCapture.of(AllOffRunner.class)) {
            CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
            rig.scheduler.awaitPendingAbove(before);
            rig.scheduler.advance(AllOffRunner.RUNNING_WAIT);

            assertThat(rig.outcome(allOff)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(log.everything()).anySatisfy(line -> assertThat(line).contains("rooms/room_1")
                .contains("still running"));
        }
        assertThat(rig.phase(running)).isEqualTo(CommandStatus.Phase.RUNNING);
        assertThat(puts()).extracting(FakeBridge.Recorded::path).containsExactly(HueRig.groupedPath(20), HOME_PATH);
    }

    @Test
    void theTenSecondDeadlineIsSharedByEveryGroupNotRestartedForEach() throws Exception {
        assertThat(AllOffRunner.RUNNING_WAIT).isEqualTo(Duration.ofSeconds(10));
        rig.kit.fake().enqueueAt(HueRig.groupedPath(20), FakeBridge.holdUntil(release, FakeBridge.json(200,
            HueRig.OK)));
        rig.kit.fake().enqueueAt(HueRig.groupedPath(21), FakeBridge.holdUntil(release, FakeBridge.json(200,
            HueRig.OK)));
        rig.kit.fake().enqueueAt(HOME_PATH, FakeBridge.json(200, HueRig.OK));
        CommandId room = rig.enqueue(Fx.ROOM_1, new OnSpec(null));
        CommandId zone = rig.enqueue(Fx.ZONE_A, new OnSpec(null));
        rig.awaitRequestFor(room, HueRig.groupedPath(20));
        rig.awaitRequestFor(zone, HueRig.groupedPath(21));
        int before = rig.scheduler.pendingTasks();

        try (LogCapture log = LogCapture.of(AllOffRunner.class)) {
            CommandId allOff = rig.enqueue(HueKinds.HOME, new AllOffSpec(null));
            rig.scheduler.awaitPendingAbove(before);
            rig.scheduler.advance(AllOffRunner.RUNNING_WAIT);

            assertThat(rig.outcome(allOff)).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(log.everything().stream().filter(line -> line.contains("still running"))).hasSize(2);
        }
    }
}
