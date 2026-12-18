package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The aims a ramp keeps for a watch of long transitions (a Hue glide is reported part-way through, so a report can lag
 * by up to a whole glide): the history of landed aims, the window of them a report is judged against, and what is kept.
 * The ramp started at 80 and glides for 60 s a step, a call every 60 s, as a wake ramp does, unless a test says
 * otherwise. The parameterised tests also run with ticks that wrap past {@code Long.MAX_VALUE}, since the ticker's
 * readings are compared as differences.
 */
class RampReachTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long WRAPPING = Long.MAX_VALUE - 100 * SECOND;

    private final ActiveRamp ramp = ActiveRampTest.ramp(0);
    private long base;
    private long glide = 60 * SECOND;
    private long latency;

    private long tick(double second) {
        return base + (long) (second * SECOND);
    }

    /** A call made at {@code callSecond} that glides for {@link #glide}; its result is taken {@link #latency} on. */
    private void glide(double units, double callSecond) {
        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false,
            new PointApplied(units, null, false, tick(callSecond) + glide, glide)), tick(callSecond) + latency);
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

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void justAfterTheThirdCallTheReachIsTheTwoGlidesThatMayStillBeReportedAndTheOneBefore(long start) {
        base = start;
        threeGlides();

        assertThat(reach(tick(120.1))).as("the second glide ended a moment ago").isEqualTo(
            new AimHistory.Span(11, 31));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void justAfterTheFourthCallTheSecondGlideIsOutOfReach(long start) {
        base = start;
        threeGlides();
        glide(41, 180);

        assertThat(reach(tick(180.1))).as("glide 2 ended 60.1 s ago").isEqualTo(new AimHistory.Span(21, 41));
        assertThat(reach(tick(125))).as("a report may lag by a whole glide").isEqualTo(new AimHistory.Span(11, 41));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void aLongWhileAfterTheLastGlideOnlyTheLastAimIsInReach(long start) {
        base = start;
        threeGlides();

        assertThat(reach(tick(400))).isEqualTo(new AimHistory.Span(31, 31));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void anAimWhoseGlideEndedExactlyAGlideAgoIsInReachAndOneNanosecondMoreIsNot(long start) {
        base = start;
        threeGlides();

        assertThat(reach(tick(180)).low()).as("the glide of 21 ended 60 s before").isEqualTo(11);
        assertThat(reach(tick(180) + 1).low()).as("a nanosecond later it is out, and 21 is the one before")
            .isEqualTo(21);
        assertThat(reach(tick(180)).high()).isEqualTo(31);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void aCallWhoseResultCameLateStillHasItsWholeTransitionAsReach(long start) {
        base = start;
        latency = 2 * SECOND;

        threeGlides();

        assertThat(reach(tick(180)).low()).as("the call's transition, not what is left of it").isEqualTo(11);
        assertThat(reach(tick(180) + 1).low()).isEqualTo(21);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void theReachOfShortStepsIsAtLeastThreeSecondsToTheNanosecond(long start) {
        base = start;
        glide = SECOND;
        glide(1, 9);
        glide(2, 19);

        assertThat(reach(tick(23))).as("the glide of 2 ended exactly 3 s before: 1 is the one before").isEqualTo(
            new AimHistory.Span(1, 2));
        assertThat(reach(tick(23) + 1)).as("a nanosecond later only the last aim").isEqualTo(
            new AimHistory.Span(2, 2));
    }

    @Test
    void aCallThatHadNoTransitionOfItsOwnIsReportableForTheLeastReachWhateverWhenItLanded() {
        ramp.pointDone(RampPoint.Kind.STEP, new Outcome.Succeeded(false,
            ActiveRampTest.landed(50, false, -5 * SECOND)), 0);

        assertThat(reach(-2 * SECOND)).as("exactly 3 s after its glide ended, with nothing before it").isEqualTo(
            new AimHistory.Span(50, 80));
        assertThat(reach(-2 * SECOND + 1)).as("a nanosecond later it only rests").isEqualTo(
            new AimHistory.Span(50, 50));
    }

    @Test
    void onShortStepsTheHistoryIsShort() {
        glide = SECOND;
        for (int call = 0; call < 10; call++) {
            glide(call, call);
        }

        assertThat(reach(tick(10))).as("the glides ending in the last 3 s and the one before them")
            .isEqualTo(new AimHistory.Span(5, 9));
        assertThat(kept()).as("glides ending from 6 s on at the last landing, and the one before")
            .containsExactly(4.0, 5.0, 6.0, 7.0, 8.0, 9.0);
    }

    @Test
    void aLongGlideAfterShortStepsDoesNotWidenTheWindowBackToTheLevelBeforeTheRamp() {
        glide = SECOND;
        for (int call = 0; call < 10; call++) {
            glide(40 + call, call);
        }
        glide = 8 * SECOND;
        glide(57, 10);

        assertThat(reach(tick(10))).as("each short aim is reportable for 3 s after it ended, whatever comes after")
            .isEqualTo(new AimHistory.Span(45, 57));
        assertThat(ramp.view().watching().history().pruned()).isTrue();
        assertThat(kept()).containsExactly(45.0, 46.0, 47.0, 48.0, 49.0, 57.0);
    }

    @Test
    void anAimThatStoppedBeingReportableIsNotBroughtBackByALaterLongerTransition() {
        glide = SECOND;
        glide(10, 0);
        glide(20, 1);
        glide = 60 * SECOND;
        glide(30, 10);

        assertThat(reach(tick(10))).as("10 ended 9 s ago and its reach was 3 s: 20 is the one before 30")
            .isEqualTo(new AimHistory.Span(20, 30));
    }

    @Test
    void theLevelBeforeTheRampIsOnlyTheAimBeforeTheFirstAimUntilAnAimHasBeenDropped() {
        AimHistory.Landed only = new AimHistory.Landed(50, 100 * SECOND, SECOND);
        AimHistory kept = new AimHistory(List.of(only), List.of(), false);
        AimHistory dropped = new AimHistory(List.of(only), List.of(), true);

        assertThat(kept.reach(80, 100 * SECOND)).isEqualTo(new AimHistory.Span(50, 80));
        assertThat(dropped.reach(80, 100 * SECOND)).as("something older was dropped, so it is not the start")
            .isEqualTo(new AimHistory.Span(50, 50));
    }

    @Test
    void theAimTheDeviceRestsAtIsAlwaysInReachEvenWhenAnOlderLongGlideIsStillReportable() {
        glide = 100 * SECOND;
        glide(10, 0);
        glide = SECOND;
        glide(95, 50);

        assertThat(reach(tick(60))).as("95 ended at 51 s and rests there; 10 may still be reported until 103 s")
            .isEqualTo(new AimHistory.Span(10, 95));
    }

    @Test
    void anAimInDoubtIsInReachWhateverItsTime() {
        threeGlides();
        ramp.aimed(70);

        assertThat(reach(tick(400))).isEqualTo(new AimHistory.Span(31, 70));
    }

    @Test
    void aCallTheDeviceRefusedLeavesTheReachWhenItsAimsAreTakenBack() {
        threeGlides();
        ramp.aimed(70);

        ramp.pointDone(RampPoint.Kind.STEP, failed(ProblemType.RATE_LIMITED), tick(121));

        assertThat(ramp.view().watching().history().doubts()).isEmpty();
        assertThat(reach(tick(400))).isEqualTo(new AimHistory.Span(31, 31));
    }

    @Test
    void aCallThatTimedOutStaysInDoubtUntilALaterCallLands() {
        threeGlides();
        ramp.aimed(41);

        ramp.pointDone(RampPoint.Kind.STEP, failed(ProblemType.DEVICE_OFFLINE), tick(180));

        assertThat(ramp.view().watching().history().doubts()).containsExactly(41.0);
        assertThat(reach(tick(190))).as("a report of its aim is the ramp's own").isEqualTo(
            new AimHistory.Span(21, 41));

        glide(41, 190);

        assertThat(ramp.view().watching().history().doubts()).isEmpty();
        assertThat(kept()).contains(41.0);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void theHistoryDropsAimsOlderThanTheirReachExceptTheOneBefore(long start) {
        base = start;
        threeGlides();
        assertThat(kept()).containsExactly(11.0, 21.0, 31.0);
        assertThat(ramp.view().watching().history().pruned()).isFalse();

        glide(41, 180);
        assertThat(kept()).as("a glide is 60 s, so 11 is the one before 21, the oldest reportable").containsExactly(
            11.0, 21.0, 31.0, 41.0);
        glide(51, 240);
        assertThat(kept()).containsExactly(21.0, 31.0, 41.0, 51.0);
        assertThat(ramp.view().watching().history().pruned()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void theHistoryKeepsTheAimBeforeTheOldestReportableAtTheEndOfItsReachAndDropsOlderOnes(long start) {
        base = start;
        for (int step = 1; step <= 10; step++) {
            glide(step, 60L * (step - 1));
        }

        assertThat(kept()).as("reach is 60 s: glides ending at 480 s or later, and the one before").containsExactly(
            7.0, 8.0, 9.0, 10.0);
        assertThat(reach(tick(600)).low()).as("9 is the oldest reportable at 600 s, and 8 the one before it is held")
            .isEqualTo(8.0);
    }

    @Test
    void noAimWithinTheReachIsEverDroppedHoweverManyShortStepsAreMadeInALongTransition() {
        for (int call = 0; call < 100; call++) {
            glide(call, call);
        }

        assertThat(kept()).as("a hundred calls within one 60 s reach").hasSize(100);
        assertThat(reach(tick(99)).low()).isZero();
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

    @ParameterizedTest
    @ValueSource(longs = {0, WRAPPING})
    void aReportableAimInTheMiddleKeepsTheAimBeforeItEvenWhenThatAimIsNoLongerReportable(long start) {
        base = start;
        glide = 60 * SECOND;
        glide(85, 0);
        glide = SECOND;
        glide(60, 1);
        glide(10, 2);
        glide = 30 * SECOND;
        glide(20, 3);

        assertThat(reach(tick(20))).as("85 and 20 are reportable; 10 is where the glide of 20 began").isEqualTo(
            new AimHistory.Span(10, 85));
        assertThat(reach(tick(20)).low()).isEqualTo(10);
    }

    @Test
    void aReportableFirstAimOfTheRampKeepsTheLevelBeforeTheRampOnlyIfNothingWasDropped() {
        glide(85, 0);

        assertThat(reach(tick(30))).isEqualTo(new AimHistory.Span(80, 85));
    }
}
