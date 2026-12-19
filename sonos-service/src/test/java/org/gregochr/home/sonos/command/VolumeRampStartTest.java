package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampStart;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.room.SonosProblems;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * How a volume ramp starts (docs/STEP-9.md 2.1, 2.3, 2.4 and the step 9c lessons): the limit on how many ramps run is
 * the install's to enforce and is held across a replacement, a ramp with no {@code startAt} starts when it was
 * accepted however long its command waited, and a group that changes ends the ramp.
 */
class VolumeRampStartTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";
    private static final String NO_FROM = """
        {"rampKey":"sleep-1","curve":"linear","to":20,"durationMs":20000}""";

    private SonosRig rig;

    @AfterEach
    void stop() {
        rig.close();
    }

    private CommandId post(int room, String body) {
        String key = rig.states.catalogue().roomOf(FakeIds.player(room)).orElseThrow().key().value();
        return rig.commands.ramp(key, Bodies.json(body), SonosRig.CLIENT);
    }

    private Optional<RampView> view(int room) {
        return rig.queues.ledger().ramp(rig.room(room));
    }

    private void installed(int room) {
        Eventually.await("the ramp to be installed", () -> view(room).isPresent());
    }

    private void levels(int... rooms) {
        for (int room : rooms) {
            rig.sonos.volumeOf(room, 40);
            rig.sonos.report(room, Bodies.volume(40));
        }
    }

    // The limit (step 9c lesson: enforced at install, held across a replacement)

    @Test
    void theRampTheStarterHandsBackCarriesTheLimitSoTheInstallEnforcesItUnderTheLocks() throws Exception {
        rig = SonosRig.rampingApart(3, 1, 2);
        levels(1, 2);
        RampRequest request = new RampRequest("k", Curve.LINEAR, 40, 20, 20_000, null, false, rig.clock.instant());
        Run run = Run.of(new QueuedCommand(new RampSpec(request),
            new CommandId(UUID.randomUUID()), rig.room(1), rig.clock.instant(), SonosRig.CLIENT),
            ExecutionContext.of(new VolumeValue(40), null, rig.room(1),
                rig.clock, rig.time.ticker(), Duration.ofSeconds(30), rig.queues.ledger()),
            rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow());

        Outcome.Executed started = new SonosRampStarter(rig.sonos, rig.states, 3).start(run, new RampSpec(request));

        assertThat(started).isInstanceOfSatisfying(Outcome.Ongoing.class, ongoing ->
            assertThat(ongoing.start().limit()).isEqualTo(new RampStart.Limit(3, SonosProblems.rampLimit())));
    }

    @Test
    void aSecondRoomsRampIsRefusedAtTheLimitAndAReplacementOnTheFirstRoomIsNot() throws Exception {
        rig = SonosRig.rampingApart(1, 1, 2);
        levels(1, 2);
        post(1, LINEAR);
        installed(1);

        CommandId refused = post(2, """
            {"rampKey":"sleep-2","curve":"linear","from":40,"to":20,"durationMs":20000}""");
        CommandId replacement = post(1, """
            {"rampKey":"sleep-3","curve":"linear","from":40,"to":10,"durationMs":20000}""");

        assertThat(rig.await(refused).outcome()).isInstanceOfSatisfying(Outcome.Failed.class, failed -> {
            assertThat(failed.problem().extensions()).containsEntry("reason", "ramp-limit");
            assertThat(failed.problem().extensions()).containsEntry("failedStep", "ramp/start");
        });
        Eventually.await("the replacement to be installed", () -> view(1).filter(ramp -> ramp.id().equals(replacement))
            .isPresent());
        assertThat(view(2)).as("the refused ramp never installed").isEmpty();
    }

    @Test
    void aRampOnAGroupWhoseMemberHasARampIsAdmittedAtTheLimitAndReplacesIt() throws Exception {
        rig = SonosRig.rampingGrouped(1, 1, 2);
        levels(1, 2);
        CommandId first = post(2, LINEAR);
        installed(2);

        CommandId second = post(1, LINEAR);
        installed(1);

        assertThat(rig.await(first).outcome()).isEqualTo(new Outcome.Cancelled(CancelReason.REPLACED, second));
        Eventually.await("the replaced ramp to leave", () -> view(2).isEmpty());
        assertThat(view(1).orElseThrow().id()).isEqualTo(second);
    }

    @Test
    void twoRoomsThatStartTogetherAtTheLimitOfOneInstallExactlyOne() throws Exception {
        rig = SonosRig.rampingApart(1, 1, 2);
        levels(1, 2);
        CheckedExecutor.Parked firstStarted = rig.checks.parkAfterNextOn(rig.room(1).path());
        CheckedExecutor.Parked secondStarted = rig.checks.parkAfterNextOn(rig.room(2).path());
        CommandId first = post(1, LINEAR);
        CommandId second = post(2, LINEAR);
        // Both starters have run, and both saw a free slot, before either ramp installs.
        firstStarted.awaitEntered();
        secondStarted.awaitEntered();

        firstStarted.release();
        secondStarted.release();
        Eventually.await("one ramp to install", () -> view(1).isPresent() || view(2).isPresent());
        CommandId refusedId = view(1).isPresent() ? second : first;
        Outcome refused = rig.await(refusedId).outcome();

        assertThat(view(1).isPresent() ^ view(2).isPresent()).as("exactly one ramp installs").isTrue();
        assertThat(refused).isInstanceOfSatisfying(Outcome.Failed.class, failed ->
            assertThat(failed.problem().extensions()).containsEntry("reason", "ramp-limit"));
    }

    // Acceptance time (step 9c lesson: an absent startAt means when the request was accepted)

    @Test
    void aRampWithNoStartAtStartsWhenItWasAcceptedHoweverLongItsCommandWaited() throws Exception {
        rig = SonosRig.ramping(1, 2);
        levels(1, 2);
        Instant accepted = rig.clock.instant();
        CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());

        post(1, LINEAR);
        parked.awaitEntered();
        rig.clock.advance(Duration.ofSeconds(10));
        parked.release();
        installed(1);

        RampView ramp = view(1).orElseThrow();
        assertThat(ramp.startAt()).as("the instant of acceptance, not of the run").isEqualTo(accepted);
        assertThat(ramp.unitsAt(rig.time.ticker().getAsLong())).as("so it is already half way along its curve")
            .isEqualTo(30.0);
    }

    @Test
    void aStartAtThatIsGivenIsNotTheAcceptanceTime() throws Exception {
        rig = SonosRig.ramping(1, 2);
        levels(1, 2);
        Instant startAt = rig.clock.instant().plusSeconds(30);

        post(1, "{\"rampKey\":\"sleep-1\",\"curve\":\"linear\",\"from\":40,\"to\":20,\"durationMs\":20000,"
            + "\"startAt\":\"" + startAt + "\"}");
        installed(1);

        assertThat(view(1).orElseThrow().startAt()).isEqualTo(startAt);
    }

    @Test
    void aRampWithNoFromReadsTheRoomsLevelWhenItsCommandRunsButStartsFromAcceptance() throws Exception {
        rig = SonosRig.ramping(1, 2);
        levels(1, 2);

        post(1, NO_FROM);
        installed(1);

        assertThat(view(1).orElseThrow().plan().fromUnits()).isEqualTo(40.0);
    }

    // A group that changes (docs/STEP-9.md 2.4 is silent: the ramp ends, and never ramps a room it does not track)

    @Test
    void aRoomJoiningTheGroupEndsTheRampExternalChangeAndNoRoomIsWrittenAgain() throws Exception {
        rig = SonosRig.ramping(1, 2, 3);
        rig.sonos.publish(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        levels(1, 2, 3);
        CommandId ramp = post(1, LINEAR);
        installed(1);
        RampPump.settle(rig, 1);
        int written = setVolumeCalls();

        rig.sonos.publish(Topologies.groups(3, new int[] {1, 2, 3}));
        RampPump.advance(rig, 1, 2);

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.EXTERNAL_CHANGE));
        assertThat(setVolumeCalls()).as("nothing written after the group changed")
            .isEqualTo(written);
    }

    @Test
    void aRoomLeavingTheGroupEndsTheRampExternalChange() throws Exception {
        rig = SonosRig.ramping(1, 2, 3);
        rig.sonos.publish(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        levels(1, 2, 3);
        CommandId ramp = post(1, LINEAR);
        installed(1);
        RampPump.settle(rig, 1);
        int written = setVolumeCalls();

        rig.sonos.publish(Topologies.groups(3, new int[] {1}, new int[] {2}, new int[] {3}));
        RampPump.advance(rig, 1, 2);

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.EXTERNAL_CHANGE));
        assertThat(setVolumeCalls()).as("nothing written after the group changed")
            .isEqualTo(written);
    }

    @Test
    void aGroupThatStaysTheSameKeepsRamping() throws Exception {
        rig = SonosRig.ramping(1, 2, 3);
        rig.sonos.publish(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        levels(1, 2, 3);
        post(1, LINEAR);
        installed(1);

        RampPump.advance(rig, 1, 2);

        assertThat(rig.sonos.calls()).contains("setVolume(1,38)", "setVolume(2,38)").doesNotContain("setVolume(3,38)",
            "setVolume(3,40)");
        assertThat(view(1)).isPresent();
    }

    private int setVolumeCalls() {
        return (int) rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).count();
    }
}
