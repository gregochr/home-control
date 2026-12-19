package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.gregochr.home.platform.core.testing.Eventually;
import org.junit.jupiter.api.Test;

/** The edges of a volume ramp: its pacing, its end, DELETE, and the refusals that are made when it starts. */
class VolumeRampEdgesTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    private SonosRig rig;
    private String lounge;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        rig.sonos.volumeOf(1, 40);
        rig.sonos.volumeOf(2, 40);
        rig.sonos.report(1, Bodies.volume(40));
        rig.sonos.report(2, Bodies.volume(40));
        lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void theNextPointIsDueAtTheNextScheduledTickAndNeverTwice() throws Exception {
        SonosRampPacing pacing = new SonosRampPacing();
        post(LINEAR);
        until(() -> view().isPresent());
        RampView ramp = view().orElseThrow();
        long first = ramp.startTick() + 2_000_000_000L;

        assertThat(pacing.nextCall(ramp, ramp.startTick())).as("a ramp not yet called is due at its start")
            .contains(ramp.startTick());
        assertThat(pacing.choose(List.of(ramp), ramp.startTick())).containsExactly(ramp);
        assertThat(pacing.nextCall(ramp, ramp.startTick())).as("the start call is not due again").contains(first);
        assertThat(pacing.choose(List.of(ramp), first)).containsExactly(ramp);
        assertThat(pacing.nextCall(ramp, first)).as("the point chosen is not due again")
            .contains(first + 2_000_000_000L);
    }

    @Test
    void aRampChosenButNotServedBecauseItsQueueWasBusyIsDueAgainAtTheSameTick() throws Exception {
        SonosRampPacing pacing = new SonosRampPacing();
        post(LINEAR);
        until(() -> view().isPresent());
        RampView ramp = view().orElseThrow();
        long first = ramp.startTick() + 2_000_000_000L;
        pacing.choose(List.of(ramp), first);

        pacing.declined(ramp);

        assertThat(pacing.nextCall(ramp, first)).as("nothing was called, so the start call is still due")
            .contains(ramp.startTick());
    }

    @Test
    void aDeclinedChoiceGivesBackTheEarlierOneAndNotNothing() throws Exception {
        SonosRampPacing pacing = new SonosRampPacing();
        post(LINEAR);
        until(() -> view().isPresent());
        RampView ramp = view().orElseThrow();
        long first = ramp.startTick() + 2_000_000_000L;
        pacing.choose(List.of(ramp), first);
        pacing.choose(List.of(ramp), first + 3_000_000_000L);

        pacing.declined(ramp);

        assertThat(pacing.nextCall(ramp, first)).as("the point chosen at the first tick is still not due again")
            .contains(first + 2_000_000_000L);
    }

    @Test
    void aDeclineOfARampThatWasNeverChosenChangesNothing() throws Exception {
        SonosRampPacing pacing = new SonosRampPacing();
        post(LINEAR);
        until(() -> view().isPresent());
        RampView ramp = view().orElseThrow();

        pacing.declined(ramp);

        assertThat(pacing.nextCall(ramp, ramp.startTick())).contains(ramp.startTick());
    }

    @Test
    void afterTheLastPointTheRampWaitsForItsEnd() throws Exception {
        SonosRampPacing pacing = new SonosRampPacing();
        post(LINEAR);
        until(() -> view().isPresent());
        RampView ramp = view().orElseThrow();
        long past = ramp.endTick() + 1;
        pacing.choose(List.of(ramp), past);

        assertThat(pacing.nextCall(ramp, past)).isEmpty();
    }

    @Test
    void aRampThatHasEndedIsForgottenAfterAWhile() throws Exception {
        SonosRampPacing pacing = new SonosRampPacing();
        post(LINEAR);
        until(() -> view().isPresent());
        RampView ramp = view().orElseThrow();
        pacing.choose(List.of(ramp), 1_000L);

        pacing.choose(List.of(), 1_000L + 5L * 60 * 1_000_000_000L + 1);

        assertThat(pacing.nextCall(ramp, 0)).as("its choice was forgotten, so its start call is due again")
            .contains(ramp.startTick());
    }

    @Test
    void aRampThatPausesAtTheEndPausesTheRoomOnce() throws Exception {
        CommandId ramp = post("""
            {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""");
        until(() -> view().isPresent());

        advance(21);
        Outcome outcome = rig.await(ramp).outcome();

        assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("pause(")).count()).isEqualTo(1);
        assertThat(rig.sonos.volumeNow(1)).isEqualTo(20);
    }

    @Test
    void aRampThatGoesNowhereStillEndsAndWritesNothing() throws Exception {
        CommandId ramp = post("""
            {"rampKey":"flat","curve":"linear","to":40,"durationMs":3000}""");
        until(() -> view().isPresent());

        advance(4);

        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume("));
    }

    @Test
    void aWriteThatFailsOnOneMemberDoesNotStopTheStepsButTheEndIsTriedAgainUntilItLands() throws Exception {
        rig.sonos.failAlways(Step.SET_VOLUME, 2, new CallResult.TimedOut<>(Step.SET_VOLUME, true));
        CommandId ramp = post(LINEAR);
        until(() -> view().isPresent());

        advance(22);

        assertThat(rig.sonos.volumeNow(1)).as("the steps went on for the room that answers").isEqualTo(20);
        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).as("the end has not landed on every room")
            .isNull();

        rig.sonos.healAll();
        advance(3);

        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.sonos.volumeNow(2)).isEqualTo(20);
    }

    @Test
    void aMembersOwnMaximumCapsWhatItIsWritten() throws Exception {
        rig.close();
        rig = SonosRig.ramping(org.gregochr.home.sonos.testing.TestSettings.of(3, 60, java.util.Map.of("room_2", 25),
            "", java.util.Map.of(), java.util.Map.of()), 1, 2);
        rig.sonos.volumeOf(1, 40);
        rig.sonos.volumeOf(2, 40);
        rig.sonos.report(1, Bodies.volume(40));
        lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        CommandId ramp = post(LINEAR);
        until(() -> view().isPresent());

        advance(4);

        assertThat(rig.sonos.volumeNow(2)).isLessThanOrEqualTo(25);
        assertThat(rig.sonos.volumeNow(1)).isBetween(30, 36);
        advance(20);
        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
    }

    @Test
    void aMemberWhoseOutputIsFixedIsLeftAlone() throws Exception {
        rig.sonos.report(2, Bodies.fixed(true));
        CommandId ramp = post(LINEAR);
        until(() -> view().isPresent());

        advance(21);

        assertThat(rig.await(ramp).outcome()).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume(2,"));
        assertThat(rig.sonos.volumeNow(1)).isEqualTo(20);
    }

    @Test
    void deleteCancelsTheRampAndAnswersWithTheCancelledOutcome() throws Exception {
        CommandId ramp = post(LINEAR);
        until(() -> view().isPresent());

        RampCommands.Cancellation cancellation = rig.commands.cancelRamp(lounge, "sleep-1");

        assertThat(cancellation).isInstanceOf(RampCommands.Cancellation.Cancelled.class);
        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.DELETED));
        assertThat(rig.commands.cancelRamp(lounge, null)).isInstanceOf(RampCommands.Cancellation.NoRamp.class);
    }

    @Test
    void deleteWithAnotherKeyLeavesTheRampAlone() throws Exception {
        post(LINEAR);
        until(() -> view().isPresent());

        assertThat(rig.commands.cancelRamp(lounge, "other")).isInstanceOf(RampCommands.Cancellation.NoRamp.class);
        assertThat(view()).isPresent();
    }

    @Test
    void deleteOfAnUnknownRoomIsRefused() {
        assertThatThrownBy(() -> rig.commands.cancelRamp("nowhere", null))
            .isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void aSecondRampOnTheSameRoomReplacesTheFirst() throws Exception {
        CommandId first = post(LINEAR);
        until(() -> view().isPresent());

        CommandId second = post("""
            {"rampKey":"sleep-2","curve":"linear","from":40,"to":10,"durationMs":20000}""");

        assertThat(rig.await(first).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.REPLACED));
        until(() -> view().filter(ramp -> ramp.id().equals(second)).isPresent());
    }

    @Test
    void aRampIsRefusedWhenAsManyOtherRoomsAreAlreadyRamping() throws Exception {
        rig.close();
        rig = SonosRig.ramping(1, 2, 3);
        rig.sonos.publish(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        rig.sonos.report(1, Bodies.volume(40));
        String kitchen = rig.states.catalogue().roomOf(FakeIds.player(3)).orElseThrow().key().value();
        rig.commands.ramp(kitchen, Bodies.json(LINEAR), SonosRig.CLIENT);
        until(() -> rig.queues.ledger().ramp(rig.room(3)).isPresent());
        SonosRampStarter starter = new SonosRampStarter(rig.sonos, rig.states, 1);

        Outcome.Executed refused = starter.start(runFor(1, new VolumeValue(40)), new RampSpec(ramp()));
        Outcome.Executed allowed = new SonosRampStarter(rig.sonos, rig.states, 2)
            .start(runFor(1, new VolumeValue(40)), new RampSpec(ramp()));

        assertThat(refused).isInstanceOfSatisfying(Outcome.Failed.class,
            failed -> assertThat(failed.problem().extensions()).containsEntry("reason", "ramp-limit"));
        assertThat(allowed).isInstanceOf(Outcome.Ongoing.class);
    }

    @Test
    void theStarterReadsEveryOtherRoomsAppliedSequenceBeforeItReadsTheRoomsLevel() throws Exception {
        List<String> order = new java.util.ArrayList<>();
        CommandLedger real = rig.queues.ledger();
        CommandLedger spy = new RecordingLedger(real, order);
        Run run = runFor(1, new VolumeValue(40), spy);

        Outcome.Executed started = new SonosRampStarter(rig.sonos, rig.states, 16)
            .start(run, new RampSpec(ramp()));

        assertThat(started).isInstanceOfSatisfying(Outcome.Ongoing.class, ongoing -> assertThat(ongoing.start()
            .memberSequences()).containsOnlyKeys(rig.room(2)));
        assertThat(order).first().isEqualTo("appliedSequence");
    }

    @Test
    void aRampWithNoVolumeAnywhereCannotStart() throws Exception {
        Outcome.Executed started = new SonosRampStarter(rig.sonos, rig.states, 16)
            .start(runFor(1, null), new RampSpec(new RampRequest("k", org.gregochr.home.platform.core.ramp.Curve.LINEAR,
                null, 10, 5_000, null, false)));

        assertThat(started).isInstanceOfSatisfying(Outcome.Failed.class,
            failed -> assertThat(failed.problem().extensions()).containsEntry("reason", "volume-unknown"));
    }

    private RampRequest ramp() {
        return new RampRequest("probe", org.gregochr.home.platform.core.ramp.Curve.LINEAR, 40, 10, 10_000, null,
            false);
    }

    private Run runFor(int number, Object before) {
        return runFor(number, before, rig.queues.ledger());
    }

    private Run runFor(int number, Object before, CommandLedger ledger) {
        org.gregochr.home.platform.core.ResourceId resource = rig.room(number);
        CommandId id = new CommandId(java.util.UUID.randomUUID());
        org.gregochr.home.platform.core.command.ExecutionContext context =
            org.gregochr.home.platform.core.command.ExecutionContext.of(before, null, resource, rig.clock,
                rig.time.ticker(), Duration.ofSeconds(30), ledger);
        return Run.of(new org.gregochr.home.platform.core.command.QueuedCommand(new RampSpec(ramp()), id, resource,
            rig.clock.instant(), SonosRig.CLIENT), context,
            rig.states.catalogue().roomOf(FakeIds.player(number)).orElseThrow());
    }

    private CommandId post(String body) {
        return rig.commands.ramp(lounge, Bodies.json(body), SonosRig.CLIENT);
    }

    private Optional<RampView> view() {
        return rig.queues.ledger().ramp(rig.room(1));
    }

    private void advance(int seconds) throws InterruptedException {
        RampPump.advance(rig, 1, seconds);
    }

    private static void until(BooleanSupplier condition) {
        Eventually.await("the ramp to reach the state", condition);
    }
}
