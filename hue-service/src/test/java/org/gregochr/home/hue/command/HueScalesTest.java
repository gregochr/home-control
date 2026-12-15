package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.Point;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.ramp.Schedule;
import org.gregochr.home.platform.core.ramp.Stepping;
import org.junit.jupiter.api.Test;

class HueScalesTest {

    private static final Scale BRIGHTNESS = HueScales.BRIGHTNESS;
    private static final long MINUTE = 60_000L;

    @Test
    void brightnessIsAPercentageOnTheBridgesTwoHundredAndFiftyFourStepScale() {
        assertThat(BRIGHTNESS.unitsPerValue()).isEqualTo(2.54);
        assertThat(BRIGHTNESS.lowestUnit()).isZero();
        assertThat(BRIGHTNESS.highestUnit()).isEqualTo(254.0);
        assertThat(BRIGHTNESS.toUnits(100.0)).isEqualTo(254.0);
        assertThat(BRIGHTNESS.toUnits(50.0)).isEqualTo(127.0);
    }

    @Test
    void linearStepsOneUnitAndWakeCountsWholePercent() {
        assertThat(BRIGHTNESS.linearStep()).isEqualTo(1.0);
        assertThat(BRIGHTNESS.wakeStep()).isEqualTo(2.54);
    }

    @Test
    void theDeviceGlidesSoTheFloorIsOnACallsTransitionNotAPointsOffset() {
        assertThat(BRIGHTNESS.stepping()).isEqualTo(Stepping.GLIDING);
    }

    @Test
    void aUnitIsSentAsAPercentageToTwoDecimalsHalfUp() {
        assertThat(BRIGHTNESS.toValue(254.0)).isEqualTo(100.0);
        assertThat(BRIGHTNESS.valueDecimals()).isEqualTo(2);
        assertThat(BRIGHTNESS.toValue(1.0)).isEqualTo(0.39);
        assertThat(BRIGHTNESS.toValue(2.0)).isEqualTo(0.79);
        assertThat(BRIGHTNESS.toValue(127.0)).isEqualTo(50.0);
        assertThat(BRIGHTNESS.toValue(0.0)).isZero();
    }

    @Test
    void everyWholeUnitSurvivesTheRoundTripToAPercentageAndBack() {
        for (int unit = 0; unit <= 254; unit++) {
            double sent = BRIGHTNESS.toValue(unit);
            assertThat(Math.round(BRIGHTNESS.toUnits(sent))).as("unit " + unit).isEqualTo(unit);
        }
    }

    @Test
    void aHueWakeRampLandsOnTheSameLevelsAsTheVolumeRampItMirrors() {
        List<Point> points = RampPlan.ofValues(Curve.WAKE, BRIGHTNESS, 0.0, 10.0, null, null, 5 * MINUTE)
            .schedule().points();

        assertThat(points.stream().map(point -> BRIGHTNESS.toValue(point.units())).toList())
            .containsExactly(2.0, 4.0, 6.0, 8.0, 10.0);
        assertThat(points.stream().map(Point::offsetMs).toList())
            .containsExactly(MINUTE, 2 * MINUTE, 3 * MINUTE, 4 * MINUTE, 5 * MINUTE);
    }

    @Test
    void aHueWakeGlideBetweenItsLevelsIsInterpolated() {
        Schedule schedule = RampPlan.ofValues(Curve.WAKE, BRIGHTNESS, 0.0, 10.0, null, null, 5 * MINUTE).schedule();

        assertThat(BRIGHTNESS.toValue(schedule.unitsAt(MINUTE / 2))).isEqualTo(1.0);
        assertThat(BRIGHTNESS.toValue(schedule.unitsAt(MINUTE))).isEqualTo(2.0);
        assertThat(BRIGHTNESS.toValue(schedule.unitsAt(3 * MINUTE / 2))).isEqualTo(3.0);
    }

    @Test
    void aOneSecondCubicRampKeepsEveryOffsetAndOnlyLengthensTheCalls() {
        Schedule schedule = RampPlan.ofValues(Curve.CUBIC, BRIGHTNESS, 100.0, 0.0, 222, 500, 1_000).schedule();

        assertThat(schedule.points()).hasSize(254);
        assertThat(schedule.points().getLast()).isEqualTo(new Point(1_000, 0.0, 500));
        for (int i = 0; i < schedule.points().size(); i++) {
            assertThat(schedule.transitionAfterMs(i)).isGreaterThanOrEqualTo(500);
        }
    }

    @Test
    void aFourHourCubicRampEndsOffAtFourHours() {
        Schedule schedule = RampPlan.ofValues(Curve.CUBIC, BRIGHTNESS, 100.0, 0.0, 222, 500, 240 * MINUTE)
            .schedule();

        assertThat(schedule.points()).hasSize(254);
        assertThat(schedule.points().getLast()).isEqualTo(new Point(240 * MINUTE, 0.0, 500));
        assertThat(schedule.points().get(252).offsetMs()).isLessThan(240 * MINUTE);
    }

    @Test
    void aColourOnlyRampOnAGroupAtAFixedBrightnessHasAPointAtEachWholeMirek() {
        Schedule schedule = RampPlan.ofValues(Curve.LINEAR, BRIGHTNESS, 40.0, 40.0, 222, 500, 30 * MINUTE)
            .schedule();

        assertThat(schedule.points()).hasSize(278);
        assertThat(schedule.points().get(0).mirek()).isEqualTo(223);
        assertThat(schedule.points().getLast()).isEqualTo(new Point(30 * MINUTE, BRIGHTNESS.toUnits(40.0), 500));
        assertThat(schedule.points().stream().map(Point::units).distinct().toList())
            .containsExactly(BRIGHTNESS.toUnits(40.0));
    }
}
