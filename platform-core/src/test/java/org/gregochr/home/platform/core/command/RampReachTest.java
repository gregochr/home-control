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
        return ramp.view().watching().history().reach(ramp.view().beforeUnits(), nowTick);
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

        assertThat(reach(180 * SECOND + SECOND / 10)).as("glide 2 ended 60.1 s ago").isEqualTo(
            new AimHistory.Span(21, 41));
        assertThat(reach(125 * SECOND)).as("a report may lag by a whole glide").isEqualTo(new AimHistory.Span(11, 41));
    }

    @Test
    void aLongWhileAfterTheLastGlideOnlyTheLastAimIsInReach() {
        threeGlides();

        assertThat(reach(400 * SECOND)).isEqualTo(new AimHistory.Span(31, 31));
    }

    @Test
    void anAimWhoseGlideEndedExactlyAGlideAgoIsInReachAndOneNanosecondMoreIsNot() {
        threeGlides();

        assertThat(reach(180 * SECOND).low()).as("the glide of 21 ended 60 s before").isEqualTo(11);
        assertThat(reach(180 * SECOND + 1).low()).as("a nanosecond later it is out, and 21 is the one before")
            .isEqualTo(21);
    }

    @Test
    void theReachFollowsTheLatestCallsTransitionAndIsAtLeastThreeSeconds() {
        for (int call = 0; call < 10; call++) {
            ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false,
                ActiveRampTest.landed(call, false, (call + 1) * SECOND)), call * SECOND);
        }

        assertThat(ramp.view().watching().history().reachNanos()).as("1 s glides").isEqualTo(3 * SECOND);
        assertThat(reach(10 * SECOND)).as("the glides ending in the last 3 s and the one before them")
            .isEqualTo(new AimHistory.Span(5, 9));
        glide(50, 10);
        assertThat(ramp.view().watching().history().reachNanos()).as("a 60 s glide").isEqualTo(60 * SECOND);
    }

    @Test
    void theHistoryKeepsTheAimBeforeTheOldestInReachAtTheEndOfItsReachAndDropsOlderOnes() {
        for (int step = 1; step <= 10; step++) {
            glide(step, 60L * (step - 1));
        }

        assertThat(kept()).as("reach is 60 s: glides ending at 480 s or later, and the one before").containsExactly(
            7.0, 8.0, 9.0, 10.0);
        assertThat(reach(600 * SECOND).low()).as("9 is the oldest in reach at 600 s, and 8 the one before it is held")
            .isEqualTo(8.0);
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
            .isEqualTo(new AimHistory.Span(21, 41));

        glide(41, 190);

        assertThat(ramp.view().watching().history().doubts()).isEmpty();
        assertThat(kept()).contains(41.0);
    }

    @Test
    void theHistoryDropsAimsOlderThanTheRetentionExceptTheOneBefore() {
        threeGlides();
        assertThat(kept()).containsExactly(11.0, 21.0, 31.0);

        glide(41, 180);
        assertThat(kept()).as("a glide is 60 s, so 11 is the one before 21, the oldest in reach").containsExactly(
            11.0, 21.0, 31.0, 41.0);
        glide(51, 240);
        assertThat(kept()).containsExactly(21.0, 31.0, 41.0, 51.0);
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
