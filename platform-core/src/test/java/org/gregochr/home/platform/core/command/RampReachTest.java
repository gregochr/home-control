package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

/**
 * The aims a ramp keeps for a watch of long transitions (a Hue glide is reported part-way through, so a report can lag
 * by most of a step): the history of landed aims, the window of them a report is judged against, and the bound on it.
 * The ramp started at 80 and glides for 60 s a step, a call every 60 s, as a wake ramp does.
 */
class RampReachTest {

    private static final long SECOND = Duration.ofSeconds(1).toNanos();
    private static final long REACH = 3 * SECOND;

    private final ActiveRamp ramp = ActiveRampTest.ramp(0);

    /** A call made at {@code callSecond} that glides for a minute and lands. */
    private void glide(double units, long callSecond) {
        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false,
            ActiveRampTest.landed(units, false, (callSecond + 60) * SECOND)), callSecond * SECOND);
    }

    /** The first three calls of a wake ramp, at 0, 60 and 120 s. */
    private void threeGlides() {
        glide(11, 0);
        glide(21, 60);
        glide(31, 120);
    }

    private AimHistory.Span reach(long nowTick) {
        return ramp.view().watching().history().reach(ramp.view().beforeUnits(), nowTick, REACH);
    }

    private List<Double> kept() {
        return ramp.view().watching().history().landed().stream().map(AimHistory.Landed::units).toList();
    }

    private static Outcome.Failed failed(ProblemType type) {
        return new Outcome.Failed(new Problem(type, "Failed", "The call failed", Map.of()));
    }

    @Test
    void beforeAnyCallHasLandedTheReachIsTheLevelBeforeTheRamp() {
        assertThat(reach(0)).isEqualTo(new AimHistory.Span(80, 80));
    }

    @Test
    void theFirstCallsReachStartsFromTheLevelBeforeTheRamp() {
        glide(11, 0);

        assertThat(reach(SECOND)).isEqualTo(new AimHistory.Span(11, 80));
    }

    @Test
    void justAfterTheThirdCallTheReachIsTheTwoGlidesThatMayStillBeReportedAndTheOneBefore() {
        threeGlides();

        assertThat(reach(120 * SECOND + SECOND / 10)).as("the second glide ended a moment ago").isEqualTo(
            new AimHistory.Span(11, 31));
    }

    @Test
    void justAfterTheFourthCallTheSecondGlideIsOutOfReach() {
        threeGlides();
        glide(41, 180);

        assertThat(reach(180 * SECOND + SECOND / 10)).isEqualTo(new AimHistory.Span(21, 41));
    }

    @Test
    void aLongWhileAfterTheLastGlideOnlyTheLastAimIsInReach() {
        threeGlides();

        assertThat(reach(400 * SECOND)).isEqualTo(new AimHistory.Span(31, 31));
    }

    @Test
    void anAimWhoseGlideEndsExactlyAtTheEdgeOfTheReachIsInIt() {
        threeGlides();

        assertThat(reach(123 * SECOND).low()).as("the glide of 21 ended 3 s before").isEqualTo(11);
        assertThat(reach(123 * SECOND + 1).low()).as("a nanosecond later it is out, and 21 is the one before")
            .isEqualTo(21);
    }

    @Test
    void anAimInDoubtIsInReachWhateverItsTime() {
        threeGlides();
        ramp.aimed(70);

        assertThat(reach(400 * SECOND)).isEqualTo(new AimHistory.Span(31, 70));
    }

    @Test
    void aCallTheDeviceRefusedLeavesTheReachWhenItsAimsAreTakenBack() {
        threeGlides();
        ramp.aimed(70);

        ramp.pointDone(RampPoint.Kind.STEP, failed(ProblemType.RATE_LIMITED), 121 * SECOND);

        assertThat(ramp.view().watching().history().doubts()).isEmpty();
        assertThat(reach(400 * SECOND)).isEqualTo(new AimHistory.Span(31, 31));
    }

    @Test
    void aCallThatTimedOutStaysInDoubtUntilALaterCallLands() {
        threeGlides();
        ramp.aimed(41);

        ramp.pointDone(RampPoint.Kind.STEP, failed(ProblemType.DEVICE_OFFLINE), 180 * SECOND);

        assertThat(ramp.view().watching().history().doubts()).containsExactly(41.0);
        assertThat(reach(190 * SECOND)).as("a report of its aim is the ramp's own")
            .isEqualTo(new AimHistory.Span(31, 41));

        glide(41, 190);

        assertThat(ramp.view().watching().history().doubts()).isEmpty();
        assertThat(kept()).contains(41.0);
    }

    @Test
    void theHistoryDropsAimsOlderThanTheRetentionExceptTheOneBefore() {
        threeGlides();
        assertThat(kept()).as("the first call's glide ended 60 s ago, and it is the only one that old").containsExactly(
            11.0, 21.0, 31.0);

        glide(41, 180);

        assertThat(kept()).containsExactly(21.0, 31.0, 41.0);
    }

    @Test
    void theHistoryIsBoundedWhateverTheTimesAreAndKeepsTheNewest() {
        for (int call = 1; call <= AimHistory.MAX_LANDED + 4; call++) {
            ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false,
                ActiveRampTest.landed(call, false, 1_000 * SECOND)), SECOND);
        }

        assertThat(kept()).hasSize(AimHistory.MAX_LANDED).startsWith(5.0).endsWith((double) AimHistory.MAX_LANDED + 4);
    }

    @Test
    void theLastTwoAimsTheOtherServicesJudgeByAreUnchangedByTheHistory() {
        threeGlides();

        assertThat(ramp.view().prevAim()).isEqualTo(21);
        assertThat(ramp.view().aim()).isEqualTo(31);

        ramp.aimed(70);

        assertThat(ramp.view().prevAim()).as("the doubt widens the pair, as it always did").isEqualTo(21);
        assertThat(ramp.view().aim()).isEqualTo(70);
    }
}
