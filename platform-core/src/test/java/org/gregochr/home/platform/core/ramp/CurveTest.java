package org.gregochr.home.platform.core.ramp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.Arrays;

import org.gregochr.home.platform.core.state.RampState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CurveTest {

    private static final double EXACT = 1e-12;

    @Test
    void cubicFallsAsTheCubeOfWhatIsLeft() {
        assertThat(Curve.CUBIC.shape(0.0)).isEqualTo(1.0);
        assertThat(Curve.CUBIC.shape(0.5)).isEqualTo(0.125);
        assertThat(Curve.CUBIC.shape(1.0)).isEqualTo(0.0);
        assertThat(Curve.CUBIC.inverse(0.125)).isCloseTo(0.5, within(EXACT));
        assertThat(Curve.CUBIC.inverse(1.0)).isEqualTo(0.0);
        assertThat(Curve.CUBIC.inverse(0.0)).isEqualTo(1.0);
    }

    @Test
    void linearFallsInAStraightLine() {
        assertThat(Curve.LINEAR.shape(0.0)).isEqualTo(1.0);
        assertThat(Curve.LINEAR.shape(0.25)).isEqualTo(0.75);
        assertThat(Curve.LINEAR.shape(1.0)).isEqualTo(0.0);
        assertThat(Curve.LINEAR.inverse(0.75)).isEqualTo(0.25);
    }

    @Test
    void logarithmicDecaysByFourOverTheRampAndNeverReachesZero() {
        assertThat(Curve.LOGARITHMIC.shape(0.0)).isEqualTo(1.0);
        assertThat(Curve.LOGARITHMIC.shape(1.0)).isCloseTo(Math.exp(-4.0), within(EXACT));
        assertThat(Curve.LOGARITHMIC.shape(0.5)).isCloseTo(Math.exp(-2.0), within(EXACT));
        assertThat(Curve.LOGARITHMIC.inverse(1.0)).isEqualTo(0.0);
        assertThat(Curve.LOGARITHMIC.inverse(Math.exp(-2.0))).isCloseTo(0.5, within(EXACT));
    }

    @Test
    void aFractionBelowWhatTheLogarithmicCurveReachesIsPastTheEndOfTheRamp() {
        assertThat(Curve.LOGARITHMIC.inverse(Math.exp(-4.0) / 2)).isGreaterThan(1.0);
        assertThat(Curve.LOGARITHMIC.inverse(Math.exp(-4.0) * 2)).isLessThan(1.0);
    }

    @ParameterizedTest
    @EnumSource(value = Curve.class, names = {"CUBIC", "LINEAR", "LOGARITHMIC"})
    void theInverseUndoesTheShape(Curve curve) {
        for (double progress = 0.0; progress <= 1.0; progress += 0.125) {
            assertThat(curve.inverse(curve.shape(progress))).isCloseTo(progress, within(1e-9));
        }
    }

    @ParameterizedTest
    @EnumSource(value = Curve.class, names = {"CUBIC", "LINEAR", "LOGARITHMIC"})
    void aContinuousShapeNeverRises(Curve curve) {
        for (double progress = 0.0; progress < 1.0; progress += 0.0625) {
            assertThat(curve.shape(progress + 0.0625)).isLessThan(curve.shape(progress));
        }
    }

    @Test
    void onlyWakeHasNoContinuousShape() {
        assertThat(Curve.CUBIC.isContinuous()).isTrue();
        assertThat(Curve.LINEAR.isContinuous()).isTrue();
        assertThat(Curve.LOGARITHMIC.isContinuous()).isTrue();
        assertThat(Curve.WAKE.isContinuous()).isFalse();
    }

    @Test
    void wakeRefusesToEvaluateAShapeOrItsInverse() {
        assertThatThrownBy(() -> Curve.WAKE.shape(0.5)).isInstanceOf(UnsupportedOperationException.class)
            .hasMessage("wake has no continuous shape");
        assertThatThrownBy(() -> Curve.WAKE.inverse(0.5)).isInstanceOf(UnsupportedOperationException.class)
            .hasMessage("wake has no continuous shape");
    }

    @Test
    void theStateLayersListOfCurveNamesEqualsTheEnumsWireNames() {
        assertThat(RampState.CURVES).containsExactlyInAnyOrderElementsOf(
            Arrays.stream(Curve.values()).map(Curve::wire).toList());
    }

    @Test
    void theWireNamesAreTheLowerCaseNames() {
        assertThat(Arrays.stream(Curve.values()).map(Curve::wire).toList())
            .containsExactly("cubic", "linear", "logarithmic", "wake");
    }
}
