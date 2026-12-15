package org.gregochr.home.platform.core.ramp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class RampPlanTest {

    private static final long MINUTE = 60_000L;

    @Test
    void aPlanFromDeviceValuesIsInUnits() {
        RampPlan plan = RampPlan.ofValues(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0, 222, 500, 35 * MINUTE);

        assertThat(plan.fromUnits()).isEqualTo(254.0);
        assertThat(plan.toUnits()).isEqualTo(0.0);
        assertThat(plan.mirekFrom()).isEqualTo(222);
        assertThat(plan.mirekTo()).isEqualTo(500);
        assertThat(plan.durationMs()).isEqualTo(35 * MINUTE);
    }

    @Test
    void theColourTemperatureIsLinearInProgressAndRounded() {
        RampPlan plan = RampPlan.ofValues(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0, 222, 500, MINUTE);

        assertThat(plan.mirekAt(0.0)).isEqualTo(222);
        assertThat(plan.mirekAt(0.5)).isEqualTo(361);
        assertThat(plan.mirekAt(1.0)).isEqualTo(500);
        assertThat(plan.mirekAt(0.001)).isEqualTo(222);
        assertThat(plan.mirekAt(0.002)).isEqualTo(223);
    }

    @Test
    void aFallingColourTemperatureRoundsHalfUp() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, RampScales.GLIDING, 10.0, 0.0, 5, 0, MINUTE);

        assertThat(plan.mirekAt(0.5)).isEqualTo(3);
        assertThat(plan.mirekAt(0.3)).isEqualTo(4);
    }

    @Test
    void aPlanWithNoColourTemperatureHasNone() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, RampScales.STEPPED, 40.0, 0.0, null, null, MINUTE);

        assertThat(plan.mirekAt(0.5)).isNull();
    }

    @Test
    void rebasingKeepsTheCurveAndToAndStartsFromTheNewLevelOverTheTimeLeft() {
        RampPlan plan = RampPlan.ofValues(Curve.LOGARITHMIC, RampScales.STEPPED, 60.0, 0.0, null, null, 25 * MINUTE);

        RampPlan rebased = plan.rebase(30.0, 10 * MINUTE);

        assertThat(rebased.curve()).isEqualTo(Curve.LOGARITHMIC);
        assertThat(rebased.scale()).isEqualTo(RampScales.STEPPED);
        assertThat(rebased.fromUnits()).isEqualTo(30.0);
        assertThat(rebased.toUnits()).isEqualTo(0.0);
        assertThat(rebased.durationMs()).isEqualTo(15 * MINUTE);
        assertThat(rebased.mirekFrom()).isNull();
        assertThat(rebased.mirekTo()).isNull();
    }

    @Test
    void rebasingCarriesTheColourTemperatureOnFromWhereItHadGotTo() {
        RampPlan plan = RampPlan.ofValues(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0, 222, 500, 40 * MINUTE);

        RampPlan rebased = plan.rebase(100.0, 20 * MINUTE);

        assertThat(rebased.mirekFrom()).isEqualTo(361);
        assertThat(rebased.mirekTo()).isEqualTo(500);
        assertThat(rebased.durationMs()).isEqualTo(20 * MINUTE);
    }

    @Test
    void aNudgeThatReachesOrPassesTheTargetLeavesNothingToChange() {
        RampPlan falling = RampPlan.ofValues(Curve.CUBIC, RampScales.STEPPED, 60.0, 20.0, null, null, 25 * MINUTE);
        RampPlan rising = RampPlan.ofValues(Curve.CUBIC, RampScales.STEPPED, 20.0, 60.0, null, null, 25 * MINUTE);

        assertThat(falling.rebase(20.0, MINUTE).fromUnits()).isEqualTo(20.0);
        assertThat(falling.rebase(5.0, MINUTE).fromUnits()).isEqualTo(20.0);
        assertThat(falling.rebase(5.0, MINUTE).schedule().points()).isEmpty();
        assertThat(rising.rebase(60.0, MINUTE).schedule().points()).isEmpty();
        assertThat(rising.rebase(90.0, MINUTE).fromUnits()).isEqualTo(60.0);
    }

    @Test
    void aNudgeAgainstTheDirectionStartsTheCurveAgainFromThere() {
        RampPlan falling = RampPlan.ofValues(Curve.CUBIC, RampScales.STEPPED, 60.0, 0.0, null, null, 25 * MINUTE);

        assertThat(falling.rebase(80.0, MINUTE).fromUnits()).isEqualTo(80.0);
        assertThat(falling.rebase(59.0, MINUTE).fromUnits()).isEqualTo(59.0);
        assertThat(falling.rebase(1.0, MINUTE).schedule().points()).hasSize(1);
    }

    @Test
    void aRebaseAtTheVeryStartIsTheWholeDurationFromTheNewLevel() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, RampScales.STEPPED, 60.0, 0.0, null, null, 25 * MINUTE);

        assertThat(plan.rebase(50.0, 0).durationMs()).isEqualTo(25 * MINUTE);
    }

    @Test
    void aRebaseOutsideTheRampOrOffTheScaleIsRejected() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, RampScales.STEPPED, 60.0, 0.0, null, null, 25 * MINUTE);

        assertThatThrownBy(() -> plan.rebase(30.0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.rebase(30.0, 25 * MINUTE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan.rebase(130.0, MINUTE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aCubicFadeFromFullBrightnessResumedHalfwayContinuesAtAnEighthNotAtTheCurrentValue() {
        RampPlan plan = RampPlan.ofValues(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0, null, null, 40 * MINUTE);

        Schedule resumed = plan.schedule().from(20 * MINUTE);

        assertThat(resumed.startUnits() / 2.54).isCloseTo(12.5, within(0.01));
        assertThat(resumed.points().getFirst().offsetMs()).isGreaterThan(20 * MINUTE);
        assertThat(resumed.points().getLast().offsetMs()).isEqualTo(40 * MINUTE);
    }

    @Test
    void aPlanNeedsACurveAScaleALengthLevelsOnTheScaleAndBothColourTemperaturesOrNeither() {
        Scale scale = RampScales.STEPPED;
        assertThatThrownBy(() -> new RampPlan(null, scale, 1.0, 0.0, null, null, 1_000))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RampPlan(Curve.LINEAR, null, 1.0, 0.0, null, null, 1_000))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RampPlan(Curve.LINEAR, scale, 1.0, 0.0, null, null, 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RampPlan(Curve.LINEAR, scale, 101.0, 0.0, null, null, 1_000))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RampPlan(Curve.LINEAR, scale, 1.0, -1.0, null, null, 1_000))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RampPlan(Curve.LINEAR, scale, 1.0, 0.0, 222, null, 1_000))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RampPlan(Curve.LINEAR, scale, 1.0, 0.0, null, 500, 1_000))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new RampPlan(Curve.LINEAR, scale, 100.0, 0.0, 222, 500, 1).durationMs()).isEqualTo(1);
    }
}
