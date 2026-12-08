package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.bridge.Lights;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.Snapshot;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/**
 * A restore with the bridge's real limiter (1 s after a group call, 100 ms after a light call) on manual time. The
 * test moves the clock only to a moment a caller is known to be waiting for, so every time asserted is exact and no
 * assertion depends on how threads interleave.
 */
class RestoreLimiterTest extends RestoreTestBase {

    private static final Duration LIGHT = Duration.ofMillis(100);
    private static final Duration GROUP = Duration.ofSeconds(1);

    private final List<Instant> sentAt = new CopyOnWriteArrayList<>();
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    @Override
    void start() throws Exception {
        rig = HueRig.limited();
    }

    @AfterEach
    @Override
    void stop() {
        release.countDown();
        super.stop();
    }

    /** Answers every light PUT and every grouped light PUT, noting the manual time each one arrived. */
    private void answerAndNoteTimes() {
        FakeBridge.Reply ok = exchange -> {
            sentAt.add(rig.kit.clock().instant());
            FakeBridge.json(200, HueRig.OK).send(exchange);
        };
        for (int number = 100; number <= 105; number++) {
            rig.kit.fake().serveAlways(HueRig.lightPath(number), ok);
        }
        rig.kit.fake().serveAlways(HueRig.groupedPath(22), ok);
        rig.kit.fake().serveAlways(HueRig.LIGHTS, exchange -> {
            sentAt.add(rig.kit.clock().instant());
            FakeBridge.json(200, lightsRead(AS_IS)).send(exchange);
        });
    }

    /** Puts a snapshot of the group in place without a read, so that the limiter has not been used yet. */
    private void snapshotWithoutARead(ResourceId group) {
        Catalogue.Group found = rig.service.catalogue().orElseThrow().group(group).orElseThrow();
        rig.service.snapshotTaken(found, Snapshot.capture(rig.kit.clock().instant(), found.lightIds(),
            Lights.read(JsonMapper.builder().build().readTree(lightsRead(AS_IS)))).snapshot());
    }

    /** Lets the caller waiting for {@code moment} go: waits until it is waiting, then moves the clock there. */
    private void goTo(Instant moment) throws InterruptedException {
        rig.kit.awaitWaitFor(moment);
        rig.kit.clock().advance(Duration.between(rig.kit.clock().instant(), moment));
    }

    @Test
    void lightsAreSentOneEveryHundredMillisecondsAndTheirFadesAllEndAtTheEndTime() throws Exception {
        answerAndNoteTimes();
        snapshotWithoutARead(Fx.ROOM_1);
        Instant start = rig.kit.clock().instant();

        Future<Outcome> call = DirectRuns.async(() -> run(Fx.ROOM_1, new RestoreSpec(LENGTH), null));
        for (int light = 1; light < 4; light++) {
            goTo(start.plus(LIGHT.multipliedBy(light)));
        }

        assertThat(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(sentAt).containsExactly(start, start.plus(LIGHT), start.plus(LIGHT.multipliedBy(2)),
            start.plus(LIGHT.multipliedBy(3)));
        for (int light = 0; light < 4; light++) {
            Instant ends = sentAt.get(light).plusMillis(durationOf(lightPuts().get(light).body()));
            assertThat(ends).as("light %d", light + 1).isEqualTo(start.plusMillis(LENGTH));
        }
    }

    private static long durationOf(String body) {
        return JsonMapper.builder().build().readTree(body).path("dynamics").path("duration").asLong();
    }

    @Test
    void lightCallsKeepToTenAndGroupCallsToOneASecondInOneMix() throws Exception {
        answerAndNoteTimes();
        Instant start = rig.kit.clock().instant();

        Future<Outcome> call = DirectRuns.async(() -> {
            run(Fx.ZONE_A, new SnapshotSpec(), null);
            run(Fx.ZONE_A, new RestoreSpec(LENGTH), null);
            run(Fx.ZONE_B, new OnSpec(null), ON);
            return run(Fx.ZONE_A, new RestoreSpec(LENGTH), null);
        });
        Instant read = start;
        Instant light1 = read.plus(GROUP);
        Instant light2 = light1.plus(LIGHT);
        Instant group = light2.plus(LIGHT);
        Instant light3 = group.plus(GROUP);
        Instant light4 = light3.plus(LIGHT);
        for (Instant moment : List.of(light1, light2, group, light3, light4)) {
            goTo(moment);
        }

        assertThat(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(sentAt).containsExactly(read, light1, light2, group, light3, light4);
    }

    /**
     * Holds the first light of a restore, queues a command on another group, and lets both go.
     *
     * @return the manual time the other group's command was sent
     */
    private Instant groupCommandDuringARestore() throws Exception {
        answerAndNoteTimes();
        snapshotWithoutARead(Fx.ROOM_1);
        Instant start = rig.kit.clock().instant();
        rig.kit.fake().enqueueAt(HueRig.lightPath(100), FakeBridge.holdUntil(release, FakeBridge.json(200,
            HueRig.OK)));

        Future<Outcome> call = DirectRuns.async(() -> run(Fx.ROOM_1, new RestoreSpec(LENGTH), null));
        rig.kit.fake().awaitRequestsTo(HueRig.lightPath(100), 1);
        CommandId other = rig.enqueue(Fx.ZONE_B, new OnSpec(null));
        // The other group's command has taken its place in the line, behind the light that was just sent.
        rig.kit.awaitWaitFor(start.plus(LIGHT));
        release.countDown();
        goTo(start.plus(LIGHT));
        rig.kit.fake().awaitRequestsTo(HueRig.groupedPath(22), 1);

        assertThat(lightPutPaths()).as("the restore has sent only its first light so far")
            .containsExactly(HueRig.lightPath(100));
        Instant sent = rig.kit.clock().instant();
        // The restore resumes after the group call's second, then 100 ms per light.
        Instant light2 = sent.plus(GROUP);
        goTo(light2);
        goTo(light2.plus(LIGHT));
        goTo(light2.plus(LIGHT.multipliedBy(2)));
        assertThat(call.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(rig.outcome(other)).isEqualTo(new Outcome.Succeeded(false, null));
        return sent;
    }

    @Test
    void anotherGroupsCommandSentDuringARestoreGoesOutBeforeTheRestOfItsLights() throws Exception {
        groupCommandDuringARestore();
        assertThat(rig.kit.fake().requests()).extracting(FakeBridge.Recorded::path).containsExactly(
            HueRig.lightPath(100), HueRig.groupedPath(22), HueRig.lightPath(101), HueRig.lightPath(102),
            HueRig.lightPath(103));
    }

    @Test
    void aGroupCommandWaitsAtMostAboutASecondBehindARestore() throws Exception {
        Instant start = rig.kit.clock().instant();
        Instant sent = groupCommandDuringARestore();
        assertThat(Duration.between(start, sent)).isLessThanOrEqualTo(Duration.ofSeconds(1));
    }
}
