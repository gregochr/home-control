package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/** The installed ramp's slot on its own: its start, its nudges, its marks and the aims it keeps for the watch. */
class ActiveRampTest {

    private static final long SECOND = Duration.ofSeconds(1).toNanos();
    private static final Instant T0 = Instant.parse("2026-12-15T20:00:00Z");
    private static final ResourceId LOUNGE = QueueHarness.room("lounge");
    private static final ResourceId KITCHEN = QueueHarness.room("kitchen");

    static ActiveRamp ramp(long startTick) {
        RampStart start = new RampStart("dusk", "body", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000), T0, startTick,
            80, false, true, Set.of(KITCHEN), List.of());
        QueuedCommand command = new QueuedCommand(new RampSpec("dusk", "body", start.plan(), false, Set.of(KITCHEN),
            List.of()), new CommandId(new UUID(1, 1)), LOUNGE, T0, "deck", 7, 0);
        return new ActiveRamp(command, LOUNGE, T0, 0, start);
    }

    static PointApplied landed(double units, boolean carriedOn, long landsAt) {
        return new PointApplied(units, null, carriedOn, landsAt);
    }

    @Test
    void aPointBeforeTheStartLeavesTheRampScheduledAndAtTheStartRunning() {
        ActiveRamp early = ramp(10 * SECOND);
        early.issuing(5 * SECOND);
        assertThat(early.view().phase()).isEqualTo(RampView.Phase.SCHEDULED);
        assertThat(early.pointInFlight()).isTrue();

        ActiveRamp due = ramp(10 * SECOND);
        due.issuing(10 * SECOND);
        assertThat(due.view().phase()).isEqualTo(RampView.Phase.RUNNING);
    }

    @Test
    void aRampThatHasNotStartedOrHasEndedIsNotRebased() {
        ActiveRamp ramp = ramp(10 * SECOND);

        assertThat(ramp.rebaseFrom(50, 5 * SECOND, 1)).as("before the start").isFalse();
        assertThat(ramp.rebaseFrom(50, 70 * SECOND, 2)).as("at or after the end").isFalse();
        assertThat(ramp.rebaseFrom(50, 40 * SECOND, 3)).as("part way").isTrue();
    }

    @Test
    void aRebaseKeepsTheLevelInsideTheScale() {
        ActiveRamp ramp = ramp(0);

        assertThat(ramp.rebaseFrom(10_000, 30 * SECOND, 1)).isTrue();

        assertThat(ramp.view().plan().fromUnits()).isEqualTo(RampRig.GLIDING.highestUnit());
    }

    @Test
    void aNudgeIsMarkedUntilItIsUnmarked() {
        ActiveRamp ramp = ramp(0);
        CommandId nudge = new CommandId(new UUID(2, 2));

        ramp.mark(nudge, KITCHEN, 5 * SECOND);

        assertThat(ramp.view().liveMark(KITCHEN, 6 * SECOND, 10 * SECOND)).isTrue();
        assertThat(ramp.view().liveMark(KITCHEN, 30 * SECOND, 10 * SECOND)).as("a mark that outlived its limit")
            .isFalse();
        assertThat(ramp.view().liveMark(LOUNGE, 6 * SECOND, 10 * SECOND)).as("another resource").isFalse();
        assertThat(ramp.unmark(nudge)).isTrue();
        assertThat(ramp.unmark(nudge)).as("already gone").isFalse();
        assertThat(ramp.view().liveMark(KITCHEN, 6 * SECOND, 10 * SECOND)).isFalse();
    }

    @Test
    void theAimsAreTheLevelBeforeTheRampUntilCallsHaveLanded() {
        ActiveRamp ramp = ramp(0);
        assertThat(ramp.view().aim()).isEqualTo(80);
        assertThat(ramp.view().prevAim()).isEqualTo(80);

        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false, landed(70, false, SECOND)), SECOND);
        assertThat(ramp.view().aim()).isEqualTo(70);
        assertThat(ramp.view().prevAim()).isEqualTo(80);

        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false, landed(60, true, 2 * SECOND)), 2 * SECOND);
        assertThat(ramp.view().aim()).isEqualTo(60);
        assertThat(ramp.view().prevAim()).isEqualTo(70);
    }

    @Test
    void aRampCanBeCancelledUntilItsDeviceIsBeingPaused() {
        ActiveRamp ramp = ramp(0);
        assertThat(ramp.commitPausing()).as("not at the end yet").isFalse();
        assertThat(ramp.view().cancellable()).isTrue();

        ramp.endTaken();
        assertThat(ramp.view().phase().ending()).isTrue();
        assertThat(ramp.view().cancellable()).isTrue();
        assertThat(ramp.commitPausing()).isTrue();

        assertThat(ramp.view().cancellable()).isFalse();
        assertThat(ramp.view().phase().ending()).isTrue();
    }

    @Test
    void anEndThatNeverLandsFailsOnlyAfterTheGrace() {
        ActiveRamp ramp = ramp(0);
        ramp.endTaken();
        Outcome.Failed failed = new Outcome.Failed(Problems.endFailed(null));

        assertThat(ramp.pointDone(RampPoint.Kind.END, failed, 61 * SECOND)).isEqualTo(ActiveRamp.Verdict.CONTINUE);
        assertThat(ramp.pointDone(RampPoint.Kind.END, failed, 122 * SECOND)).isEqualTo(ActiveRamp.Verdict.FAILED);
    }

    @Test
    void aCommandThatOverridesTheRampsFamilyEndsItAndAnyOtherDoesNot() {
        ActiveRamp ramp = ramp(0);
        CommandSpec overriding = FakeCommandSpec.named("set").family(RampRig.LIGHTING)
            .onRamp(family -> new RampEffect.Cancel(CancelReason.OVERRIDDEN)).build();

        assertThat(ramp.overriddenBy(overriding)).contains(CancelReason.OVERRIDDEN);
        assertThat(ramp.overriddenBy(FakeCommandSpec.named("volume").family("volume").build())).isEmpty();
    }

    private ActiveRamp landedTwice() {
        ActiveRamp ramp = ramp(0);
        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false, landed(100, false, SECOND)), SECOND);
        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false, landed(102, false, 2 * SECOND)), 2 * SECOND);
        return ramp;
    }

    private static Outcome.Failed rateLimited() {
        return new Outcome.Failed(
            new Problem(ProblemType.RATE_LIMITED, "Rate limited", "The device refused", Map.of()));
    }

    private static Outcome.Failed timedOut() {
        return new Outcome.Failed(new Problem(ProblemType.DEVICE_OFFLINE, "Device offline", "No answer", Map.of()));
    }

    private void bandIs(ActiveRamp ramp, double low, double high) {
        assertThat(ramp.view().prevAim()).as("low end").isEqualTo(low);
        assertThat(ramp.view().aim()).as("high end").isEqualTo(high);
    }

    @Test
    void theViewIsRepublishedAfterTheDeviceRefusedTheCallInProgress() {
        ActiveRamp ramp = landedTwice();
        ramp.aimed(130);
        RampView widened = ramp.view();
        assertThat(widened.watching().history().doubts()).containsExactly(130.0);

        ramp.aimRefused();

        RampView after = ramp.view();
        assertThat(after).isNotSameAs(widened);
        assertThat(after.watching().history().doubts()).isEmpty();
        bandIs(ramp, 100, 102);
    }

    @Test
    void aPointCannotCarryANegativeTransition() {
        assertThatThrownBy(() -> new PointApplied(1, null, false, 0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new PointApplied(1, null, false, 5).transitionNanos()).isZero();
    }

    @Test
    void aimedWidensTheBandAtSendBeforeTheResultIsTaken() {
        ActiveRamp ramp = landedTwice();

        ramp.aimed(130);

        bandIs(ramp, 100, 130);
    }

    @Test
    void aRetryAfterARateLimitKeepsTheBandOnTheLastLandedAimAndNotOnTheRefusedOne() {
        ActiveRamp ramp = landedTwice();
        ramp.aimed(110);
        ramp.aimed(111);

        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false, landed(111, false, 3 * SECOND)), 3 * SECOND);

        bandIs(ramp, 102, 111);
    }

    @Test
    void aCallTheDeviceRefusedTakesItsAimsBackToTheLastLandedOnes() {
        ActiveRamp ramp = landedTwice();
        ramp.aimed(110);
        ramp.aimed(111);

        ramp.pointDone(RampPoint.Kind.STEP, rateLimited(), 3 * SECOND);

        bandIs(ramp, 100, 102);
    }

    @Test
    void aCallThatTimedOutMayHaveBeenAppliedSoItsAimStaysInTheBand() {
        ActiveRamp ramp = landedTwice();
        ramp.aimed(130);

        ramp.pointDone(RampPoint.Kind.STEP, timedOut(), 3 * SECOND);

        bandIs(ramp, 100, 130);
    }

    @Test
    void aRefusedCallTakesBackOnlyItsOwnAimsAndNotAnEarlierCallThatTimedOut() {
        ActiveRamp ramp = landedTwice();
        ramp.aimed(130);
        ramp.pointDone(RampPoint.Kind.STEP, timedOut(), 3 * SECOND);
        ramp.aimed(140);

        ramp.pointDone(RampPoint.Kind.STEP, rateLimited(), 4 * SECOND);

        bandIs(ramp, 100, 130);
    }

    @Test
    void aCallThatLandsEndsTheDoubtAboutTheEarlierOnes() {
        ActiveRamp ramp = landedTwice();
        ramp.aimed(130);
        ramp.pointDone(RampPoint.Kind.STEP, timedOut(), 3 * SECOND);
        ramp.aimed(105);

        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false, landed(105, false, 4 * SECOND)), 4 * SECOND);

        bandIs(ramp, 102, 105);
    }

    @Test
    void aDeclinedPointChangesNoBand() {
        ActiveRamp ramp = landedTwice();

        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(true, null), 3 * SECOND);

        bandIs(ramp, 100, 102);
    }

    @Test
    void aCallTheCallerSaysWasCertainlyNotAppliedTakesItsAimsBackWithNoResultToJudge() {
        ActiveRamp ramp = landedTwice();
        ramp.aimed(110);

        ramp.aimRefused();

        bandIs(ramp, 100, 102);
    }

    @Test
    void aRefusalWithNoCallInProgressChangesNothing() {
        ActiveRamp ramp = landedTwice();

        ramp.aimRefused();

        bandIs(ramp, 100, 102);
    }
}
