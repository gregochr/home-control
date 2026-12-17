package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A ramp writes every member of the group a group volume writes, and that includes a member that has no catalogue key
 * (rooms 2 and 3 are both called Study here): it is written at the same level under the global cap, with no override
 * check, and a failure on it is a failure like any other.
 */
class VolumeRampKeylessTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":20,"to":60,"durationMs":20000}""";
    private static final String SLEEP = """
        {"rampKey":"sleep-1","curve":"linear","from":20,"to":60,"durationMs":20000,"thenOff":true}""";
    private static final CallResult.Failure<Void> TIMEOUT = new CallResult.TimedOut<>(Step.SET_VOLUME, true);

    private SonosRig rig;
    private RampRunners runners;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(TestSettings.volumes(3, 30, Map.of("room_1", 60)), 1, 2, 3);
        Topology flat = Topologies.grouped(2, 1, 2, 3);
        List<Player> players = flat.players().stream().map(player -> FakeSonos.number(player.id()) == 1 ? player
            : new Player(player.id(), "Study", player.address(), player.bootSeq())).toList();
        rig.sonos.publish(new Topology(players, flat.groups(), flat.nonRooms(), flat.vanished(), 2));
        assertThat(rig.states.catalogue().roomOf(FakeIds.player(2))).isEmpty();
        for (int room = 1; room <= 3; room++) {
            rig.sonos.volumeOf(room, 20);
            rig.sonos.report(room, Bodies.volume(20));
        }
        runners = new RampRunners(rig.sonos, rig.states, rig.locks, SonosRampSettings.DEFAULT);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private CommandId rampOf(String body) {
        String key = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        CommandId ramp = rig.commands.ramp(key, Bodies.json(body), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(rig.room(1)).isPresent());
        return ramp;
    }

    private RampView install(String body) {
        rampOf(body);
        return rig.queues.ledger().ramp(rig.room(1)).orElseThrow();
    }

    private Outcome.Executed run(RampPoint point) throws Exception {
        ResourceId resource = rig.room(1);
        ExecutionContext context = ExecutionContext.of(null, null, resource, rig.clock, rig.time.ticker(),
            Duration.ofSeconds(30), rig.queues.ledger());
        Run run = Run.of(new QueuedCommand(new RampSpec(new RampRequest("probe",
            org.gregochr.home.platform.core.ramp.Curve.LINEAR, 20, 60, 20_000, null, false)),
            new CommandId(UUID.randomUUID()), resource, rig.clock.instant(), SonosRig.CLIENT), context,
            rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow());
        return runners.point(run, point);
    }

    private List<String> volumeCalls() {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).toList();
    }

    @Test
    void aStepWritesAMemberWithNoKeyAtTheSameLevelAsTheKeyedRooms() throws Exception {
        RampView view = install(LINEAR);

        Outcome.Executed outcome = run(RampPoint.of(view.id(), view.startTick(), RampPoint.Kind.STEP));

        assertThat(outcome).isInstanceOfSatisfying(Outcome.Succeeded.class,
            succeeded -> assertThat(succeeded.applied()).isNotNull());
        assertThat(volumeCalls()).as("the keyed room, then the members with no key")
            .containsExactlyInAnyOrder("setVolume(1,20)", "setVolume(2,20)", "setVolume(3,20)")
            .first().isEqualTo("setVolume(1,20)");
    }

    @Test
    void everyStepOfARampWritesTheMemberWithNoKey() throws Exception {
        rampOf(LINEAR);

        RampPump.advance(rig, 1, 3);

        assertThat(volumeCalls()).contains("setVolume(2,22)", "setVolume(3,22)");
    }

    @Test
    void theEndWritesAMemberWithNoKeyUnderTheGlobalCap() throws Exception {
        RampView view = install(LINEAR);

        Outcome.Executed outcome = run(RampPoint.of(view.id(), view.endTick(), RampPoint.Kind.END));

        assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
        assertThat(volumeCalls()).containsExactlyInAnyOrder("setVolume(1,60)", "setVolume(2,30)", "setVolume(3,30)")
            .first().isEqualTo("setVolume(1,60)");
    }

    @Test
    void aFailureOnAMemberWithNoKeyFailsTheEnd() throws Exception {
        RampView view = install(LINEAR);
        rig.sonos.failAlways(Step.SET_VOLUME, 3, TIMEOUT);

        Outcome.Executed outcome = run(RampPoint.of(view.id(), view.endTick(), RampPoint.Kind.END));

        assertThat(outcome).isInstanceOf(Outcome.Failed.class);
        assertThat(volumeCalls()).contains("setVolume(1,60)", "setVolume(2,30)");
    }

    @Test
    void aFailureOnTheOnlyMemberTheStepWritesFailsTheStep() throws Exception {
        RampView view = install(LINEAR);
        rig.sonos.failAlways(Step.SET_VOLUME, 1, TIMEOUT);
        rig.sonos.failAlways(Step.SET_VOLUME, 2, TIMEOUT);
        rig.sonos.failAlways(Step.SET_VOLUME, 3, TIMEOUT);

        assertThat(run(RampPoint.of(view.id(), view.startTick(), RampPoint.Kind.STEP)))
            .isInstanceOf(Outcome.Failed.class);
    }

    @Test
    void aRampThatPausesPausesAfterWritingTheMemberWithNoKey() throws Exception {
        CommandId ramp = rampOf(SLEEP);

        RampPump.advance(rig, 1, 21);

        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(volumeCalls()).contains("setVolume(2,30)", "setVolume(3,30)");
        assertThat(rig.sonos.calls()).contains("pause(1)");
    }
}
