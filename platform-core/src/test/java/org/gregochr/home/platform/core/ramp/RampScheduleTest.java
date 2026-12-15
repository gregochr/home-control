package org.gregochr.home.platform.core.ramp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** Where the points of each curve sit, worked out here from the formulas in docs/PLAN.md step 9. */
class RampScheduleTest {

    private static final long MINUTE = 60_000L;
    private static final long T35 = 35 * MINUTE;
    private static final long T25 = 25 * MINUTE;

    private static RampPlan plan(Curve curve, Scale scale, double from, double to, long duration) {
        return RampPlan.ofValues(curve, scale, from, to, null, null, duration);
    }

    private static List<Point> points(Curve curve, Scale scale, double from, double to, long duration) {
        return plan(curve, scale, from, to, duration).schedule().points();
    }

    private static Point at(List<Point> points, double units) {
        return points.stream().filter(point -> Math.abs(point.units() - units) < 1e-9).findFirst().orElseThrow();
    }

    // cubic and linear on a gliding device

    @Test
    void cubicPutsAPointAtEachWholeUnitWhereTheCubeRootSaysAndOffAtTheEnd() {
        List<Point> points = points(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0, T35);

        assertThat(points).hasSize(254);
        assertThat(points.getFirst().units()).isEqualTo(253.0);
        assertThat(points.getFirst().offsetMs()).isEqualTo(Math.round((1 - Math.cbrt(253.0 / 254)) * T35));
        assertThat(at(points, 127.0).offsetMs()).isEqualTo(Math.round((1 - Math.cbrt(127.0 / 254)) * T35));
        assertThat(at(points, 1.0).offsetMs()).isEqualTo(Math.round((1 - Math.cbrt(1.0 / 254)) * T35));
        assertThat(points.getLast()).isEqualTo(new Point(T35, 0.0, null));
    }

    @Test
    void linearOnAGlidingDeviceStepsOneUnitAtEqualGaps() {
        List<Point> points = points(Curve.LINEAR, RampScales.GLIDING, 100.0, 0.0, T35);

        assertThat(points).hasSize(254);
        for (int i = 0; i < 253; i++) {
            assertThat(points.get(i).units()).isEqualTo(253.0 - i);
            assertThat(points.get(i).offsetMs()).isEqualTo(Math.round((i + 1) / 254.0 * T35));
        }
    }

    @Test
    void aFractionalStartHasTheWholeUnitsStrictlyBelowItThenTheTarget() {
        List<Point> points = points(Curve.LINEAR, RampScales.GLIDING, 59.84, 0.0, T35);

        assertThat(points).hasSize(152);
        assertThat(points.getFirst().units()).isEqualTo(151.0);
        assertThat(points.getFirst().offsetMs()).isEqualTo(Math.round((1 - 151.0 / 151.9936) * T35));
        assertThat(points.get(150).units()).isEqualTo(1.0);
        assertThat(points.getLast()).isEqualTo(new Point(T35, 0.0, null));
    }

    @Test
    void aStartBelowTheFirstWholeUnitHasOnlyTheEndPoint() {
        assertThat(points(Curve.CUBIC, RampScales.GLIDING, 0.39, 0.0, T35)).containsExactly(
            new Point(T35, 0.0, null));
        assertThat(points(Curve.LINEAR, RampScales.GLIDING, 0.39, 0.0, T35)).containsExactly(
            new Point(T35, 0.0, null));
    }

    @Test
    void aTargetThatIsNotAWholeUnitHasTheWholeUnitsAboveItThenTheTarget() {
        List<Point> points = points(Curve.LINEAR, RampScales.GLIDING, 20.0, 10.0, T35);

        double target = 10.0 * 2.54;
        assertThat(points.getLast().units()).isEqualTo(target);
        assertThat(points.get(points.size() - 2).units()).isEqualTo(26.0);
        assertThat(points.getFirst().units()).isEqualTo(50.0);
    }

    @Test
    void theHighestAndLowestStartsAreOnTheScale() {
        assertThat(points(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0, T35).getFirst().units()).isEqualTo(253.0);
        assertThat(points(Curve.CUBIC, RampScales.GLIDING, 0.0, 100.0, T35).getLast())
            .isEqualTo(new Point(T35, 254.0, null));
        assertThat(points(Curve.LINEAR, RampScales.STEPPED, 1.0, 0.0, T25)).containsExactly(
            new Point(T25, 0.0, null));
        assertThat(points(Curve.LINEAR, RampScales.STEPPED, 0.0, 100.0, T25).getLast())
            .isEqualTo(new Point(T25, 100.0, null));
    }

    // logarithmic

    @Test
    void logarithmicPutsALevelAtEachWholeVolumeWhereTheExponentialSays() {
        List<Point> points = points(Curve.LOGARITHMIC, RampScales.STEPPED, 40.0, 0.0, T25);

        assertThat(points).hasSize(40);
        assertThat(points.getFirst().units()).isEqualTo(39.0);
        assertThat(at(points, 20.0).offsetMs()).isEqualTo(Math.round(-Math.log(20.0 / 40) / 4 * T25));
        assertThat(at(points, 1.0).offsetMs()).isEqualTo(Math.round(-Math.log(1.0 / 40) / 4 * T25));
        assertThat(points.getLast()).isEqualTo(new Point(T25, 0.0, null));
    }

    @Test
    void levelsPastTheEndOfTheExponentialAreDroppedAndTheRampJumpsToTheTargetAtTheDuration() {
        List<Point> from60 = points(Curve.LOGARITHMIC, RampScales.STEPPED, 60.0, 0.0, T25);
        List<Point> from100 = points(Curve.LOGARITHMIC, RampScales.STEPPED, 100.0, 0.0, T25);

        assertThat(from60).hasSize(59);
        assertThat(from60.get(from60.size() - 2).units()).isEqualTo(2.0);
        assertThat(from60.getLast()).isEqualTo(new Point(T25, 0.0, null));
        assertThat(from100).hasSize(99);
        assertThat(from100.get(from100.size() - 2).units()).isEqualTo(2.0);
        assertThat(from100.getLast()).isEqualTo(new Point(T25, 0.0, null));
        assertThat(from100).noneMatch(point -> point.offsetMs() > T25);
    }

    @Test
    void aRisingLogarithmicRampFirstJumpsToTheLowestLevelItsCurveHasAlreadyReached() {
        List<Point> sonos = points(Curve.LOGARITHMIC, RampScales.STEPPED, 0.0, 60.0, T25);
        List<Point> hue = points(Curve.LOGARITHMIC, RampScales.GLIDING, 0.0, 100.0, T25);

        assertThat(sonos.getFirst()).isEqualTo(new Point(0, 1.0, null));
        assertThat(sonos.get(1).units()).isEqualTo(2.0);
        assertThat(sonos.get(1).offsetMs()).isEqualTo(Math.round((1 + Math.log(2.0 / 60) / 4) * T25));
        assertThat(hue.getFirst()).isEqualTo(new Point(0, 4.0, null));
        assertThat(hue.get(1).units()).isEqualTo(5.0);
    }

    @Test
    void aRisingRampWithNoUnreachableLevelHasNoJump() {
        assertThat(points(Curve.LOGARITHMIC, RampScales.STEPPED, 0.0, 40.0, T25).getFirst().offsetMs())
            .isGreaterThan(0);
        assertThat(points(Curve.CUBIC, RampScales.GLIDING, 0.0, 100.0, T25).getFirst().offsetMs())
            .isGreaterThan(0);
    }

    // linear on a stepping device

    @Test
    void linearOnAVolumeStepsTwoLevelsAtEqualGapsThenTheTarget() {
        List<Point> points = points(Curve.LINEAR, RampScales.STEPPED, 40.0, 0.0, T25);

        assertThat(points).hasSize(20);
        for (int i = 0; i < 19; i++) {
            assertThat(points.get(i)).isEqualTo(new Point((i + 1) * 75_000L, 38.0 - 2 * i, null));
        }
        assertThat(points.getLast()).isEqualTo(new Point(T25, 0.0, null));
    }

    @Test
    void aOddStartHasALastStepOfOneLevelAtTheSameGap() {
        List<Point> points = points(Curve.LINEAR, RampScales.STEPPED, 41.0, 0.0, T25);

        assertThat(points).hasSize(21);
        assertThat(points.get(19).units()).isEqualTo(1.0);
        assertThat(points.get(19).offsetMs()).isEqualTo(Math.round(20 * (double) T25 / 21));
        assertThat(points.getLast()).isEqualTo(new Point(T25, 0.0, null));
    }

    @Test
    void risingLinearOnAVolumeStepsUpByTwoThenLandsOnTheTarget() {
        List<Point> points = points(Curve.LINEAR, RampScales.STEPPED, 0.0, 5.0, 3 * MINUTE);

        assertThat(points).containsExactly(new Point(MINUTE, 2.0, null), new Point(2 * MINUTE, 4.0, null),
            new Point(3 * MINUTE, 5.0, null));
    }

    @Test
    void oneLevelApartIsJustTheTarget() {
        assertThat(points(Curve.LINEAR, RampScales.STEPPED, 0.0, 1.0, 3 * MINUTE)).containsExactly(
            new Point(3 * MINUTE, 1.0, null));
        assertThat(points(Curve.LINEAR, RampScales.STEPPED, 2.0, 0.0, 3 * MINUTE)).containsExactly(
            new Point(3 * MINUTE, 0.0, null));
    }

    // the 500 ms floor, per device

    @Test
    void aShortGapOnASteppingDevicePushesTheLaterPoints() {
        List<Point> points = points(Curve.LOGARITHMIC, RampScales.STEPPED, 100.0, 0.0, 10_000);

        assertThat(points.get(0)).isEqualTo(new Point(500, 99.0, null));
        assertThat(points.get(1)).isEqualTo(new Point(1_000, 98.0, null));
        assertThat(points.get(2)).isEqualTo(new Point(1_500, 97.0, null));
        assertThat(points.getLast()).isEqualTo(new Point(10_000, 0.0, null));
        for (int i = 1; i < points.size(); i++) {
            assertThat(points.get(i).offsetMs() - points.get(i - 1).offsetMs()).isGreaterThanOrEqualTo(500);
        }
    }

    @Test
    void thePushKeepsTheRawGapWhenItIsLongEnough() {
        List<Point> points = points(Curve.LOGARITHMIC, RampScales.STEPPED, 100.0, 0.0, 400_000);

        long firstRaw = Math.round(-Math.log(99.0 / 100) / 4 * 400_000);
        long secondRaw = Math.round(-Math.log(98.0 / 100) / 4 * 400_000);
        assertThat(points.get(0).offsetMs()).isEqualTo(firstRaw);
        assertThat(points.get(1).offsetMs()).isEqualTo(firstRaw + (secondRaw - firstRaw));
    }

    @Test
    void pointsThePushWouldLeaveLessThanAFloorBeforeTheEndAreDroppedAndNothingFollowsTheEnd() {
        List<Point> points = points(Curve.LINEAR, RampScales.STEPPED, 100.0, 0.0, 1_000);

        assertThat(points).containsExactly(new Point(500, 98.0, null), new Point(1_000, 0.0, null));
        assertThat(points(Curve.LINEAR, RampScales.STEPPED, 100.0, 0.0, 400)).containsExactly(
            new Point(400, 0.0, null));
    }

    @Test
    void aGlidingDeviceKeepsEveryOffsetAndOnlyLengthensTheShortCalls() {
        Schedule schedule = plan(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0, 1_000).schedule();

        assertThat(schedule.points()).hasSize(254);
        assertThat(schedule.points().getFirst().offsetMs()).isEqualTo(Math.round((1 - Math.cbrt(253.0 / 254)) * 1_000));
        assertThat(schedule.points().getLast().offsetMs()).isEqualTo(1_000);
        for (int i = 0; i < schedule.points().size(); i++) {
            assertThat(schedule.transitionAfterMs(i)).isGreaterThanOrEqualTo(500);
        }
        assertThat(schedule.transitionAfterMs(0)).isEqualTo(500);
    }

    // wake

    @Test
    void wakeRaisesTheVolumeAtEqualGapsByTheHalfUpFormula() {
        List<Point> points = points(Curve.WAKE, RampScales.STEPPED, 10.0, 60.0, 30 * MINUTE);

        assertThat(points).hasSize(30);
        assertThat(points.getFirst()).isEqualTo(new Point(MINUTE, 12.0, null));
        assertThat(points.get(1)).isEqualTo(new Point(2 * MINUTE, 13.0, null));
        assertThat(points.getLast()).isEqualTo(new Point(30 * MINUTE, 60.0, null));
    }

    @Test
    void wakeFromZeroToFiveInTwoMinutesSendsThreeAtSixtySecondsGoingUpAndTwoGoingDown() {
        assertThat(points(Curve.WAKE, RampScales.STEPPED, 0.0, 5.0, 2 * MINUTE)).containsExactly(
            new Point(MINUTE, 3.0, null), new Point(2 * MINUTE, 5.0, null));
        assertThat(points(Curve.WAKE, RampScales.STEPPED, 5.0, 0.0, 2 * MINUTE)).containsExactly(
            new Point(MINUTE, 2.0, null), new Point(2 * MINUTE, 0.0, null));
    }

    @Test
    void wakeUnderAMinuteIsOneStepAtTheDuration() {
        assertThat(points(Curve.WAKE, RampScales.STEPPED, 0.0, 5.0, 30_000)).containsExactly(
            new Point(30_000, 5.0, null));
        assertThat(points(Curve.WAKE, RampScales.STEPPED, 0.0, 5.0, 1_000)).containsExactly(
            new Point(1_000, 5.0, null));
        assertThat(points(Curve.WAKE, RampScales.STEPPED, 0.0, 5.0, 59_999)).containsExactly(
            new Point(59_999, 5.0, null));
    }

    @Test
    void wakeWithFewerMinutesThanLevelsTakesAStepPerMinute() {
        List<Point> points = points(Curve.WAKE, RampScales.STEPPED, 0.0, 50.0, 5 * MINUTE);

        assertThat(points).hasSize(5);
        assertThat(points.get(0)).isEqualTo(new Point(MINUTE, 10.0, null));
        assertThat(points.get(1)).isEqualTo(new Point(2 * MINUTE, 20.0, null));
        assertThat(points.getLast()).isEqualTo(new Point(5 * MINUTE, 50.0, null));
    }

    @Test
    void wakeWithFewerLevelsThanMinutesTakesAStepPerLevel() {
        List<Point> points = points(Curve.WAKE, RampScales.STEPPED, 10.0, 13.0, 30 * MINUTE);

        assertThat(points).containsExactly(new Point(10 * MINUTE, 11.0, null), new Point(20 * MINUTE, 12.0, null),
            new Point(30 * MINUTE, 13.0, null));
    }

    @Test
    void wakeOnAGlidingDeviceCountsWholePercentSoItLandsOnTheSameLevelsAsTheVolume() {
        List<Point> points = points(Curve.WAKE, RampScales.GLIDING, 0.0, 10.0, 5 * MINUTE);

        assertThat(points).hasSize(5);
        assertThat(points.get(0).units()).isEqualTo(2 * 2.54);
        assertThat(points.get(1).units()).isEqualTo(4 * 2.54);
        assertThat(points.get(0).offsetMs()).isEqualTo(MINUTE);
        assertThat(points.getLast()).isEqualTo(new Point(5 * MINUTE, RampScales.GLIDING.toUnits(10.0), null));
        assertThat(RampScales.GLIDING.toValue(points.get(0).units())).isEqualTo(2.0);
    }

    @Test
    void wakeOfLessThanAWholePercentStillTakesOneStepToTheTarget() {
        assertThat(points(Curve.WAKE, RampScales.GLIDING, 10.0, 10.2, 5 * MINUTE)).containsExactly(
            new Point(5 * MINUTE, RampScales.GLIDING.toUnits(10.2), null));
    }

    // colour temperature

    @Test
    void colourTemperatureIsLinearInProgressWhateverTheBrightnessCurve() {
        RampPlan plan = RampPlan.ofValues(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0, 222, 500, T35);

        List<Point> points = plan.schedule().points();

        for (Point point : points) {
            double progress = point.offsetMs() / (double) T35;
            assertThat(point.mirek()).isBetween((int) Math.round(222 + progress * 278) - 1,
                (int) Math.round(222 + progress * 278) + 1);
        }
        assertThat(points.getFirst().mirek()).isEqualTo(222);
        assertThat(points.getLast().mirek()).isEqualTo(500);
    }

    @Test
    void aRisingBrightnessRampCarriesTheColourTemperatureAlong() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, RampScales.GLIDING, 0.0, 100.0, 500, 222, T35);

        List<Point> points = plan.schedule().points();

        assertThat(points.getFirst().mirek()).isEqualTo((int) Math.round(500 - 278.0 / 254));
        assertThat(points.getLast().mirek()).isEqualTo(222);
        assertThat(at(points, 127.0).mirek()).isEqualTo(361);
    }

    @Test
    void aColourOnlyRampHasAPointAtEachWholeMirekThenTheTarget() {
        RampPlan plan = RampPlan.ofValues(Curve.CUBIC, RampScales.GLIDING, 50.0, 50.0, 222, 225, 3 * MINUTE);

        double level = RampScales.GLIDING.toUnits(50.0);
        assertThat(plan.schedule().points()).containsExactly(new Point(MINUTE, level, 223),
            new Point(2 * MINUTE, level, 224), new Point(3 * MINUTE, level, 225));
    }

    @Test
    void aColourOnlyRampFallsToo() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, RampScales.GLIDING, 50.0, 50.0, 400, 397, 3 * MINUTE);

        double level = RampScales.GLIDING.toUnits(50.0);
        assertThat(plan.schedule().points()).containsExactly(new Point(MINUTE, level, 399),
            new Point(2 * MINUTE, level, 398), new Point(3 * MINUTE, level, 397));
    }

    @Test
    void aColourOnlyRampOfOneMirekIsJustItsEnd() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, RampScales.GLIDING, 50.0, 50.0, 300, 301, MINUTE);

        assertThat(plan.schedule().points()).containsExactly(
            new Point(MINUTE, RampScales.GLIDING.toUnits(50.0), 301));
    }

    // a ramp that changes nothing

    @Test
    void aRampThatChangesNothingHasNoPointsAndHoldsItsLevel() {
        for (Curve curve : Curve.values()) {
            Schedule schedule = plan(curve, RampScales.STEPPED, 30.0, 30.0, MINUTE).schedule();

            assertThat(schedule.points()).isEmpty();
            assertThat(schedule.unitsAt(MINUTE / 2)).isEqualTo(30.0);
            assertThat(schedule.unitsAt(MINUTE)).isEqualTo(30.0);
        }
        RampPlan sameMirek = RampPlan.ofValues(Curve.CUBIC, RampScales.GLIDING, 50.0, 50.0, 300, 300, MINUTE);
        assertThat(sameMirek.schedule().points()).isEmpty();
    }

    @Test
    void aRampWithNoColourAndNoBrightnessChangeIsEmptyOnEitherDevice() {
        assertThat(plan(Curve.WAKE, RampScales.GLIDING, 0.0, 0.0, MINUTE).schedule().points()).isEmpty();
        assertThat(plan(Curve.CUBIC, RampScales.GLIDING, 100.0, 100.0, MINUTE).schedule().points()).isEmpty();
    }
}
