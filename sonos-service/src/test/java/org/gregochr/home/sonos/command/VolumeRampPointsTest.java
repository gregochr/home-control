package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** One point of a volume ramp at a time, run straight on the runner, against the in-memory speakers. */
class VolumeRampPointsTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";
    private static final CallResult.Failure<Void> TIMEOUT = new CallResult.TimedOut<>(Step.SET_VOLUME, true);

    private SonosRig rig;
    private RampRunners runners;
    private CommandId rampId;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        rig.sonos.volumeOf(1, 40);
        rig.sonos.volumeOf(2, 40);
        rig.sonos.report(1, Bodies.volume(40));
        rig.sonos.report(2, Bodies.volume(40));
        rig.sonos.transportOf(1, TransportState.PLAYING);
        runners = new RampRunners(rig.sonos, rig.states, rig.locks, SonosRampSettings.DEFAULT);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private RampView install(String body) {
        String lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        rampId = rig.commands.ramp(lounge, Bodies.json(body), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(rig.room(1)).isPresent());
        return rig.queues.ledger().ramp(rig.room(1)).orElseThrow();
    }

    private Outcome.Executed run(RampPoint point) throws Exception {
        return run(point, rig.queues.ledger());
    }

    private Outcome.Executed run(RampPoint point, CommandLedger ledger) throws Exception {
        return runners.point(runFor(ledger), point);
    }

    private Run runFor(CommandLedger ledger) {
        ResourceId resource = rig.room(1);
        ExecutionContext context = ExecutionContext.of(null, null, resource, rig.clock, rig.time.ticker(),
            Duration.ofSeconds(30), ledger);
        Run run = Run.of(new QueuedCommand(new RampSpec(new RampRequest("probe",
            org.gregochr.home.platform.core.ramp.Curve.LINEAR, 40, 20, 20_000, null, false)),
            new CommandId(UUID.randomUUID()), resource, rig.clock.instant(), SonosRig.CLIENT), context,
            rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow());
        return run;
    }

    private RampPoint step(RampView view) {
        return RampPoint.of(view.id(), view.startTick(), RampPoint.Kind.STEP);
    }

    private RampPoint end(RampView view) {
        return RampPoint.of(view.id(), view.endTick(), RampPoint.Kind.END);
    }

    private List<String> volumeCalls() {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).toList();
    }

    private long pauses() {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("pause(")).count();
    }

    @Test
    void aPointOfAnotherRampDoesNothing() throws Exception {
        RampView view = install(LINEAR);

        Outcome.Executed outcome = run(RampPoint.of(new CommandId(UUID.randomUUID()), view.startTick(),
            RampPoint.Kind.STEP));

        assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(volumeCalls()).isEmpty();
    }

    @Test
    void aHoldPointIsNotOursToApply() throws Exception {
        RampView view = install(LINEAR);

        Outcome.Executed outcome = run(RampPoint.hold(view.id(), view.startTick(),
            new RampPoint.Hold(30, null, SonosKinds.VOLUME)));

        assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(volumeCalls()).isEmpty();
    }

    @Test
    void aStepWritesTheCurveLevelToEveryRoomOfTheGroup() throws Exception {
        RampView view = install(LINEAR);

        Outcome.Executed outcome = run(step(view));

        assertThat(outcome).isInstanceOfSatisfying(Outcome.Succeeded.class,
            succeeded -> assertThat(succeeded.applied()).isNotNull());
        assertThat(volumeCalls()).containsExactly("setVolume(1,40)", "setVolume(2,40)");
    }

    @Test
    void aStepAfterAnotherCommandWroteTheRoomCancelsTheRampAsOverriddenAndWritesNothing() throws Exception {
        RampView view = install(LINEAR);
        rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, Long.MAX_VALUE / 2);

        run(step(view));

        assertThat(rig.await(rampId).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class, cancelled -> {
            assertThat(cancelled.reason()).isEqualTo(CancelReason.OVERRIDDEN);
            assertThat(cancelled.by()).as("a write found at a point has no command to name").isNull();
        });
        assertThat(volumeCalls()).as("the room that was not overridden is still written").containsExactly(
            "setVolume(1,40)");
    }

    @Test
    void aRoomWithALiveNudgeMarkIsLeftAloneAndTheRampIsNotCancelled() throws Exception {
        RampView view = install(LINEAR);
        rig.queues.ledger().markRebase(rig.room(1), view.id(), rig.room(2), new CommandId(UUID.randomUUID()));
        rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, Long.MAX_VALUE / 2);

        run(step(view));

        assertThat(rig.queues.ledger().ramp(rig.room(1))).isPresent();
        assertThat(volumeCalls()).containsExactly("setVolume(1,40)");
    }

    @Test
    void aStepWhenEveryRoomIsFixedWritesNothingFailsAsGroupVolumeDoesAndEndsTheRamp() throws Exception {
        RampView view = install(LINEAR);
        rig.sonos.report(1, Bodies.fixed(true));
        rig.sonos.report(2, Bodies.fixed(true));

        Outcome.Executed outcome = run(step(view));

        assertThat(outcome).isEqualTo(DeviceOutcomes.fixedVolume());
        assertThat(volumeCalls()).isEmpty();
        assertThat(rig.await(rampId).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.EXTERNAL_CHANGE));
    }

    @Test
    void aStepThatFailsOnEveryRoomFails() throws Exception {
        RampView view = install(LINEAR);
        rig.sonos.failAlways(Step.SET_VOLUME, TIMEOUT);

        assertThat(run(step(view))).isInstanceOf(Outcome.Failed.class);
    }

    @Test
    void aStepThatFailsOnOneRoomStillCountsAsApplied() throws Exception {
        RampView view = install(LINEAR);
        rig.sonos.failAlways(Step.SET_VOLUME, 2, TIMEOUT);

        assertThat(run(step(view))).isInstanceOfSatisfying(Outcome.Succeeded.class,
            succeeded -> assertThat(succeeded.applied()).isNotNull());
    }

    @Test
    void aStepWhenTheRoomIsNoLongerInAGroupFails() throws Exception {
        RampView view = install(LINEAR);
        Run waiting = runFor(rig.queues.ledger());
        rig.sonos.publish(Topologies.of(9, 2));

        assertThat(runners.point(waiting, step(view))).isInstanceOf(Outcome.Failed.class);
        assertThat(volumeCalls()).isEmpty();
    }

    @Test
    void theEndWritesTheTargetAndSucceeds() throws Exception {
        RampView view = install(LINEAR);

        Outcome.Executed outcome = run(end(view));

        assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
        assertThat(volumeCalls()).containsExactly("setVolume(1,20)", "setVolume(2,20)");
        assertThat(pauses()).isZero();
    }

    @Test
    void anEndThatFailsToWriteFails() throws Exception {
        RampView view = install(LINEAR);
        rig.sonos.failAlways(Step.SET_VOLUME, 1, TIMEOUT);

        assertThat(run(end(view))).isInstanceOf(Outcome.Failed.class);
        assertThat(pauses()).isZero();
    }

    @Test
    void anEndWhenEveryRoomIsFixedWritesNothingDoesNotPauseAndEndsTheRamp() throws Exception {
        RampView view = install("""
            {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""");
        rig.sonos.report(1, Bodies.fixed(true));
        rig.sonos.report(2, Bodies.fixed(true));

        assertThat(run(end(view))).isEqualTo(new Outcome.Succeeded(false, null));
        assertThat(pauses()).isZero();
        assertThat(rig.await(rampId).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.EXTERNAL_CHANGE));
    }

    @Test
    void aRampThatGoesNowhereEndsWithoutAWriteAndPausesOnlyIfAsked() throws Exception {
        RampView flat = install("""
            {"rampKey":"flat","curve":"linear","to":40,"durationMs":3000}""");

        assertThat(run(end(flat))).isInstanceOfSatisfying(Outcome.Succeeded.class,
            succeeded -> assertThat(succeeded.applied()).isNotNull());
        assertThat(volumeCalls()).isEmpty();
        assertThat(pauses()).isZero();
    }

    @Test
    void aPauseThatCannotBeCommittedBecauseTheRampWasCancelledIsNotMade() throws Exception {
        RampView view = install("""
            {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""");
        List<String> order = new ArrayList<>();
        RecordingLedger ledger = new RecordingLedger(rig.queues.ledger(), order);
        ledger.refuseCommit();

        assertThat(run(end(view), ledger)).isEqualTo(new Outcome.Succeeded(false, null));

        assertThat(pauses()).isZero();
    }

    @Test
    void aGroupThatChangesWhileTheCommitPointIsTakenEndsTheRampAsDoneWithoutAPause() throws Exception {
        RampView view = install("""
            {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""");
        RecordingLedger ledger = new RecordingLedger(rig.queues.ledger(), new ArrayList<>());
        ledger.grantCommitThen(() -> rig.sonos.publish(Topologies.groups(9, new int[] {1}, new int[] {2})));

        assertThat(run(end(view), ledger)).isInstanceOfSatisfying(Outcome.Succeeded.class,
            succeeded -> assertThat(succeeded.applied()).as("past the commit point the ramp is done").isNotNull());

        assertThat(pauses()).isZero();
    }

    @Test
    void aSetVolumeOnAMemberThatLandsAfterTheCommitEndsTheRampAsDoneWithoutAPause() throws Exception {
        RampView view = install("""
            {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""");
        RecordingLedger ledger = new RecordingLedger(rig.queues.ledger(), new ArrayList<>());
        // It cannot cancel a ramp that has committed, so it writes; the pause is not the ramp's to make then.
        ledger.grantCommitThen(() -> rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME,
            Long.MAX_VALUE / 2));

        assertThat(run(end(view), ledger)).isInstanceOfSatisfying(Outcome.Succeeded.class,
            succeeded -> assertThat(succeeded.applied()).as("past the commit point the ramp is done").isNotNull());

        assertThat(pauses()).isZero();
    }

    @Test
    void aRampCancelledWhileAPointWaitsDoesNotWriteTheRoomsAfterTheOneItWasWriting() throws Exception {
        RampView view = install(LINEAR);
        Gate gate = rig.sonos.hold(Step.SET_VOLUME, 1);
        try {
            rig.scheduler.advance(Duration.ofSeconds(2));
            gate.awaitEntered();

            RampCommands.cancel(rig.queues, rig.room(1), null);
        } finally {
            gate.release();
        }

        assertThat(rig.await(rampId).outcome()).isInstanceOf(Outcome.Cancelled.class);
        assertThat(view).isNotNull();
        assertThat(volumeCalls()).noneMatch(call -> call.startsWith("setVolume(2,"));
    }

    @Test
    void aRampThatGoesNowhereAndPausesPausesWithoutAWrite() throws Exception {
        install("""
            {"rampKey":"flat","curve":"linear","to":40,"durationMs":3000,"thenOff":true}""");

        advance(4);

        assertThat(rig.await(rampId).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(volumeCalls()).isEmpty();
        assertThat(pauses()).isEqualTo(1);
    }

    @Test
    void anEndRetriedAfterItsPauseFailedGoesStraightToThePauseWithoutWritingAgain() throws Exception {
        install("""
            {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":3000,"thenOff":true}""");
        rig.sonos.failAlways(Step.PAUSE, 1, new CallResult.TimedOut<>(Step.PAUSE, true));
        advance(4);
        assertThat(rig.queues.status(rampId).orElseThrow().outcome()).as("the pause has not landed").isNull();
        rig.sonos.healAll();
        rig.sonos.clearCalls();

        advance(4);

        assertThat(rig.await(rampId).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(volumeCalls()).as("the target was written by the first attempt").isEmpty();
        assertThat(pauses()).isEqualTo(1);
    }

    private void advance(int seconds) {
        RampPump.advance(rig, 1, seconds);
    }
}
