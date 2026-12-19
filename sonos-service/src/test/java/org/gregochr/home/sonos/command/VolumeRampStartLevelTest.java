package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A volume ramp writes its start level at once (docs/STEP-9.md 2.2, 2.3; F9-1), however far the room is from it, and
 * the room's old level reported after that is not mistaken for someone else's change.
 */
class VolumeRampStartLevelTest {

    private static final String SLOW = """
        {"rampKey":"wake","curve":"linear","from":11,"to":14,"durationMs":60000}""";

    private SonosRig rig;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        rig.sonos.volumeOf(1, 40);
        rig.sonos.volumeOf(2, 40);
        rig.sonos.report(1, Bodies.volume(40));
        rig.sonos.report(2, Bodies.volume(40));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void aRisingRampWithAFromWritesItsFromToEveryTrackedRoomAtOnceAndBeforeAnyPoint() throws Exception {
        post("""
            {"rampKey":"wake","curve":"linear","from":11,"to":40,"durationMs":60000}""");
        installed();

        RampPump.settle(rig, 1);

        assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).toList())
            .as("the start level, once for each room, and nothing else yet")
            .containsExactlyInAnyOrder("setVolume(1,11)", "setVolume(2,11)");
        assertThat(rig.sonos.volumeNow(1)).isEqualTo(11);
    }

    @Test
    void thePointsFollowTheStartWriteAlongTheCurve() throws Exception {
        post("""
            {"rampKey":"wake","curve":"linear","from":11,"to":40,"durationMs":60000}""");
        installed();
        RampPump.settle(rig, 1);

        RampPump.advance(rig, 1, 30);

        double expected = view().orElseThrow().schedule().unitsAt(30_000);
        assertThat(rig.sonos.volumeNow(1)).as("the last level the curve crossed by 30 s").isEqualTo((int) expected);
        assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(1,")).findFirst())
            .contains("setVolume(1,11)");
    }

    @Test
    void theRoomsOldLevelReportedAfterTheStartWriteDoesNotRebaseOrEndTheRamp() throws Exception {
        CommandId ramp = post("""
            {"rampKey":"wake","curve":"linear","from":11,"to":40,"durationMs":60000}""");
        installed();
        RampPump.settle(rig, 1);
        Eventually.await("the start write to arm the ramp", () -> view().filter(RampView::armed).isPresent());

        reported(1, 40);

        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).isNull();
        assertThat(view().orElseThrow().plan().fromUnits())
            .as("not rebased from the old level").isEqualTo(11.0);
    }

    @Test
    void aLevelOutsideTheOldAndTheStartLevelsStillRebasesTheRamp() throws Exception {
        post("""
            {"rampKey":"wake","curve":"linear","from":11,"to":40,"durationMs":60000}""");
        installed();
        RampPump.settle(rig, 1);
        Eventually.await("the start write to arm the ramp", () -> view().filter(RampView::armed).isPresent());

        reported(1, 5);

        assertThat(view().orElseThrow().plan().fromUnits())
            .as("rebased to the level reported").isEqualTo(5.0);
    }

    @Test
    void aFallingRampWithAFromWritesItAtOnceWhileTheRoomIsAtAnotherLevel() throws Exception {
        rig.sonos.volumeOf(1, 30);
        rig.sonos.report(1, Bodies.volume(30));
        post("""
            {"rampKey":"sleep","curve":"linear","from":25,"to":10,"durationMs":60000}""");
        installed();

        RampPump.settle(rig, 1);

        assertThat(rig.sonos.calls()).contains("setVolume(1,25)");
        assertThat(rig.sonos.volumeNow(1)).isEqualTo(25);
    }

    @Test
    void aRampWithAFutureStartWritesItsStartLevelAtItsStartAndNotWhenItIsInstalled() throws Exception {
        Instant startAt = rig.clock.instant().plusSeconds(30);
        post("{\"rampKey\":\"wake\",\"curve\":\"linear\",\"from\":11,\"to\":40,\"durationMs\":60000,"
            + "\"startAt\":\"" + startAt + "\"}");
        installed();

        RampPump.settle(rig, 1);
        assertThat(rig.sonos.calls()).noneMatch(call -> call.startsWith("setVolume("));
        RampPump.advance(rig, 1, 30);

        assertThat(rig.sonos.calls()).contains("setVolume(1,11)");
    }

    @Test
    void aRampThatStartsLateWritesTheCurvesLevelAtThatMomentNotItsFrom() throws Exception {
        CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());
        post("""
            {"rampKey":"wake","curve":"linear","from":10,"to":40,"durationMs":60000}""");
        parked.awaitEntered();
        rig.clock.advance(Duration.ofSeconds(30));
        parked.release();
        installed();

        RampPump.settle(rig, 1);

        assertThat(rig.sonos.calls()).contains("setVolume(1,24)").doesNotContain("setVolume(1,10)");
    }

    @Test
    void aReplacingRampWritesItsOwnStartLevelAtOnce() throws Exception {
        post("""
            {"rampKey":"first","curve":"linear","from":11,"to":40,"durationMs":60000}""");
        installed();
        RampPump.settle(rig, 1);

        CommandId second = post("""
            {"rampKey":"second","curve":"linear","from":35,"to":10,"durationMs":60000}""");
        Eventually.await("the replacement to be installed",
            () -> view().filter(ramp -> ramp.id().equals(second)).isPresent());
        RampPump.settle(rig, 1);

        assertThat(rig.sonos.calls()).contains("setVolume(1,35)", "setVolume(2,35)");
    }

    @Test
    void aStartWriteThatFailsIsNotRepeatedAtOnceAndTheNextCallIsTheFirstPoint() throws Exception {
        rig.sonos.failAlways(Step.SET_VOLUME, 1, new CallResult.TimedOut<>(Step.SET_VOLUME, true));
        post("""
            {"rampKey":"sleep","curve":"linear","from":40,"to":20,"durationMs":20000}""");
        installed();

        RampPump.settle(rig, 1);
        rig.sonos.healAll();
        RampPump.advance(rig, 1, 1);

        assertThat(setVolumes(1)).as("one attempt at the start, nothing before the first point")
            .containsExactly("setVolume(1,40)");

        RampPump.advance(rig, 1, 1);

        assertThat(setVolumes(1)).containsExactly("setVolume(1,40)", "setVolume(1,38)");
    }

    @Test
    void aNudgeBeforeAFutureStartDoesNotRebaseTheRampSoItsStartWritesItsOwnFromAtTheStartTick() throws Exception {
        Instant startAt = rig.clock.instant().plusSeconds(30);
        post("{\"rampKey\":\"sleep\",\"curve\":\"linear\",\"from\":25,\"to\":10,\"durationMs\":60000,"
            + "\"startAt\":\"" + startAt + "\"}");
        installed();
        RampPump.settle(rig, 1);

        rig.runQueued(1, new VolumeStepSpec(VolumeStepSpec.Direction.DOWN, 1, 3, 60));
        RampPump.settle(rig, 1);

        assertThat(view().orElseThrow().plan().fromUnits())
            .as("a ramp that has not started is not rebased")
            .isEqualTo(25.0);
        assertThat(setVolumes(1)).as("only the nudge's own write so far").containsExactly("setVolume(1,37)");

        RampPump.advance(rig, 1, 30);

        assertThat(setVolumes(1)).as("at the start tick, the ramp's own from").containsExactly("setVolume(1,37)",
            "setVolume(1,25)");
    }

    @Test
    void aMembersOwnOlderLevelReportedAfterTheStartWriteDoesNotRebaseOrEndTheRampWhenItIsAboveTheBand()
        throws Exception {
        roomTwoAt(60);
        CommandId ramp = startedRamp();

        reportOldLevelOfRoomTwo(60);

        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).isNull();
        assertThat(view().orElseThrow().plan().fromUnits())
            .as("not rebased up to the member's old level")
            .isEqualTo(11.0);
    }

    @Test
    void membersOnBothSidesOfTheFromAreNeitherOfThemTakenForAChange() throws Exception {
        roomTwoAt(5);
        CommandId ramp = startedRamp();

        reportOldLevelOfRoomTwo(5);
        reported(1, 40);

        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).isNull();
        assertThat(view().orElseThrow().plan().fromUnits())
            .as("neither old level rebased the ramp").isEqualTo(11.0);
    }

    @Test
    void onceTwoAimsHaveLandedAMembersOldLevelIsNoLongerToleratedAndRebasesTheRamp() throws Exception {
        roomTwoAt(5);
        startedRamp();
        RampPump.advance(rig, 1, 5);
        assertThat(view().orElseThrow().aim()).as("two aims have landed, so the before span is out of the band")
            .isGreaterThan(11.0);

        reportOldLevelOfRoomTwo(5);

        assertThat(view().orElseThrow().plan().fromUnits())
            .as("the ramp rebased from the old levels (both rooms' are now out of the band)")
            .isNotEqualTo(11.0);
    }

    @Test
    void aLaggingLevelIsToleratedJustAfterTheStartLandsButNotOnceTheFirstAimsReachHasLapsed() throws Exception {
        roomTwoAt(60);
        post(SLOW);
        installed();
        RampPump.settle(rig, 1);
        Eventually.await("the start write to arm the ramp", () -> view().filter(RampView::armed).isPresent());
        assertThat(view().orElseThrow().schedule().points().get(0).offsetMs()).as("no second aim for a while")
            .isGreaterThan(5_000);

        RampPump.advance(rig, 1, 1);
        reported(2, 60);

        assertThat(view().orElseThrow().plan().fromUnits())
            .as("1 s after the start landed: tolerated")
            .isEqualTo(11.0);

        RampPump.advance(rig, 1, 3);
        reported(2, 60);

        assertThat(view().orElseThrow().plan().fromUnits())
            .as("the same level 4 s after, with no second aim yet, rebased the ramp")
            .isNotEqualTo(11.0);
    }

    @Test
    void aStartWriteRefusedWithoutReachingTheSpeakerLeavesNothingStaleAndTheReachRunsFromTheFirstAimThatLands()
        throws Exception {
        roomTwoAt(60);
        rig.sonos.failAlways(Step.SET_VOLUME, new CallResult.Refused<>(Refusal.INVALID_ARGS, 402, Step.SET_VOLUME));
        post(SLOW);
        installed();
        RampPump.settle(rig, 1);

        RampView refused = view().orElseThrow();
        assertThat(refused.armed()).as("nothing landed").isFalse();
        assertThat(refused.watching().aimLast()).as("the refused aim was taken back").isNull();
        assertThat(refused.watching().aimPrev()).isNull();
        assertThat(rig.sonos.volumeNow(1)).as("the speaker never saw it").isEqualTo(40);
        assertThat(setVolumes(1)).as("the start is not repeated at once").hasSize(1);

        rig.sonos.healAll();
        long first = refused.schedule().points().get(0).offsetMs();
        RampPump.advance(rig, 1, (int) (first / 1000) + 1);
        Eventually.await("the first point to land and arm the ramp", () -> view().filter(RampView::armed).isPresent());
        assertThat(view().orElseThrow().watching().history().landed()).as("one aim, the first point").hasSize(1);
        reported(2, 60);

        assertThat(view().orElseThrow().plan().fromUnits())
            .as("just after the first aim landed: tolerated")
            .isEqualTo(11.0);

        RampPump.advance(rig, 1, 4);
        reported(2, 60);

        assertThat(view().orElseThrow().plan().fromUnits())
            .as("the old level, 4 s after the first aim and with no second, rebased the ramp")
            .isNotEqualTo(11.0);
    }

    private void roomTwoAt(int level) {
        rig.sonos.volumeOf(2, level);
        rig.sonos.report(2, Bodies.volume(level));
    }

    /** Posts a rising ramp from 11 and waits until its start write has landed and armed it. */
    private CommandId startedRamp() throws Exception {
        CommandId ramp = post("""
            {"rampKey":"wake","curve":"linear","from":11,"to":40,"durationMs":60000}""");
        installed();
        RampPump.settle(rig, 1);
        Eventually.await("the start write to arm the ramp", () -> view().filter(RampView::armed).isPresent());
        return ramp;
    }

    private void reportOldLevelOfRoomTwo(int level) {
        reported(2, level);
    }

    /**
     * A room reports a volume, which republishes every room: the watch has judged each tracked room (its own and the
     * ramp's members) and the verdicts are applied before this returns.
     */
    private void reported(int player, int level) {
        int tracked = view().orElseThrow().bases().size();
        int judged = rig.judged();
        rig.sonos.report(player, Bodies.volume(level));
        Eventually.await("the watch to finish judging each tracked room",
            () -> rig.judged() >= judged + tracked);
        RampPump.settle(rig, 1);
    }

    private List<String> setVolumes(int room) {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(" + room + ",")).toList();
    }

    private CommandId post(String body) {
        String key = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        return rig.commands.ramp(key, Bodies.json(body), SonosRig.CLIENT);
    }

    private Optional<RampView> view() {
        return rig.queues.ledger().ramp(rig.room(1));
    }

    private void installed() {
        Eventually.await("the ramp to be installed", () -> view().isPresent());
    }
}
