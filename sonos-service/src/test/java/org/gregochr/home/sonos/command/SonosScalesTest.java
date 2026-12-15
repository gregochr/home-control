package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.Point;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.ramp.Schedule;
import org.gregochr.home.platform.core.ramp.Stepping;
import org.junit.jupiter.api.Test;

class SonosScalesTest {

    private static final Scale VOLUME = SonosScales.VOLUME;
    private static final long MINUTE = 60_000L;

    @Test
    void volumeIsOneUnitALevelFromZeroToAHundred() {
        assertThat(VOLUME.unitsPerValue()).isEqualTo(1.0);
        assertThat(VOLUME.lowestUnit()).isZero();
        assertThat(VOLUME.highestUnit()).isEqualTo(100.0);
        assertThat(VOLUME.valueDecimals()).isZero();
        assertThat(VOLUME.toUnits(37.0)).isEqualTo(37.0);
        assertThat(VOLUME.toValue(37.0)).isEqualTo(37.0);
    }

    @Test
    void linearStepsTwoLevelsAndWakeOne() {
        assertThat(VOLUME.linearStep()).isEqualTo(2.0);
        assertThat(VOLUME.wakeStep()).isEqualTo(1.0);
    }

    @Test
    void aSpeakerStepsSoTheFloorIsOnTheGapBetweenPoints() {
        assertThat(VOLUME.stepping()).isEqualTo(Stepping.STEPPED);
    }

    @Test
    void aOneSecondLogarithmicRampFromAHundredKeepsAtMostTheOneLevelThatFitsBeforeTheEnd() {
        Schedule schedule = RampPlan.ofValues(Curve.LOGARITHMIC, VOLUME, 100.0, 0.0, null, null, 1_000).schedule();

        assertThat(schedule.points()).containsExactly(new Point(500, 99.0, null), new Point(1_000, 0.0, null));
    }

    @Test
    void aFourHourLogarithmicRampFromSixtyEndsAtZeroOnTheDeadline() {
        Schedule schedule = RampPlan.ofValues(Curve.LOGARITHMIC, VOLUME, 60.0, 0.0, null, null, 240 * MINUTE)
            .schedule();

        assertThat(schedule.points()).hasSize(59);
        assertThat(schedule.points().getLast()).isEqualTo(new Point(240 * MINUTE, 0.0, null));
        assertThat(schedule.unitsAt(240 * MINUTE - 1)).isEqualTo(2.0);
    }

    @Test
    void theSteppedValueIsTheLastLevelCrossed() {
        Schedule schedule = RampPlan.ofValues(Curve.LINEAR, VOLUME, 40.0, 0.0, null, null, 25 * MINUTE).schedule();

        assertThat(schedule.unitsAt(0)).isEqualTo(40.0);
        assertThat(schedule.unitsAt(74_999)).isEqualTo(40.0);
        assertThat(schedule.unitsAt(75_000)).isEqualTo(38.0);
        assertThat(schedule.unitsAt(25 * MINUTE)).isZero();
    }

    @Test
    void aWakeRampFromZeroToOneHundredInAnHourStepsAMinuteAtATimeIsTheMirrorOfHueWake() {
        List<Point> points = RampPlan.ofValues(Curve.WAKE, VOLUME, 0.0, 100.0, null, null, 60 * MINUTE)
            .schedule().points();

        assertThat(points).hasSize(60);
        assertThat(points.getFirst()).isEqualTo(new Point(MINUTE, 2.0, null));
        assertThat(points.getLast()).isEqualTo(new Point(60 * MINUTE, 100.0, null));
    }

    @Test
    void aVolumeNudgeRebasesTheSleepCurveFromTheNewLevelOverTheTimeLeft() {
        RampPlan plan = RampPlan.ofValues(Curve.LOGARITHMIC, VOLUME, 40.0, 0.0, null, null, 25 * MINUTE);

        RampPlan rebased = plan.rebase(30.0, 10 * MINUTE);

        assertThat(rebased.durationMs()).isEqualTo(15 * MINUTE);
        assertThat(rebased.schedule().points().getFirst().units()).isEqualTo(29.0);
        assertThat(rebased.schedule().points().getLast()).isEqualTo(new Point(15 * MINUTE, 0.0, null));
    }
}
