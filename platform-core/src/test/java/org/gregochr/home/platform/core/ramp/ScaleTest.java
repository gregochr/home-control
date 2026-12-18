package org.gregochr.home.platform.core.ramp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

class ScaleTest {

    @Test
    void aWholePercentIsSnappedToAWholeUnitSoTheLevelsBelowItAreWholeToo() {
        assertThat(RampScales.GLIDING.toUnits(100.0)).isEqualTo(254.0);
        assertThat(RampScales.GLIDING.toUnits(0.0)).isEqualTo(0.0);
        assertThat(RampScales.STEPPED.toUnits(37.0)).isEqualTo(37.0);
    }

    @Test
    void aPercentThatIsNotAWholeUnitKeepsItsFraction() {
        assertThat(RampScales.GLIDING.toUnits(59.84)).isCloseTo(151.9936, within(1e-9));
        assertThat(RampScales.GLIDING.toUnits(0.39)).isCloseTo(0.9906, within(1e-9));
    }

    @Test
    void aValueAMillionthOfAUnitFromAWholeUnitIsNotSnapped() {
        assertThat(RampScales.STEPPED.toUnits(5.000001)).isEqualTo(5.000001);
        assertThat(RampScales.STEPPED.toUnits(4.999999)).isEqualTo(4.999999);
    }

    @Test
    void unitsAreSentAsAPercentageToTwoDecimalsHalfUp() {
        assertThat(RampScales.GLIDING.toValue(254.0)).isEqualTo(100.0);
        assertThat(RampScales.GLIDING.toValue(1.0)).isEqualTo(0.39);
        assertThat(RampScales.GLIDING.toValue(151.0)).isEqualTo(59.45);
        assertThat(RampScales.GLIDING.toValue(0.0)).isEqualTo(0.0);
        Scale quarters = new Scale(8.0, 0.0, 800.0, 1.0, 1.0, Stepping.GLIDING, 2);
        assertThat(quarters.toValue(1.0)).isEqualTo(0.13);
    }

    @Test
    void aVolumeIsSentAsAWholeLevelHalfUp() {
        assertThat(RampScales.STEPPED.toValue(7.0)).isEqualTo(7.0);
        assertThat(RampScales.STEPPED.toValue(7.5)).isEqualTo(8.0);
        assertThat(RampScales.STEPPED.toValue(7.4)).isEqualTo(7.0);
    }

    @Test
    void aDeviceGlidesOnlyIfItsSteppingSaysSo() {
        assertThat(RampScales.GLIDING.gliding()).isTrue();
        assertThat(RampScales.STEPPED.gliding()).isFalse();
    }

    @Test
    void theRangeIncludesItsBothEnds() {
        assertThat(RampScales.STEPPED.contains(0.0)).isTrue();
        assertThat(RampScales.STEPPED.contains(100.0)).isTrue();
        assertThat(RampScales.STEPPED.contains(100.0 + 1e-12)).isTrue();
        assertThat(RampScales.STEPPED.contains(-1e-12)).isTrue();
        assertThat(RampScales.STEPPED.contains(100.5)).isFalse();
        assertThat(RampScales.STEPPED.contains(-0.5)).isFalse();
    }

    @Test
    void aScaleNeedsPositiveSizesANonNegativeDecimalCountAndANonEmptyRange() {
        assertThatThrownBy(() -> new Scale(0.0, 0.0, 10.0, 1.0, 1.0, Stepping.STEPPED, 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Scale(1.0, 0.0, 10.0, 0.0, 1.0, Stepping.STEPPED, 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Scale(1.0, 0.0, 10.0, 1.0, 0.0, Stepping.STEPPED, 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Scale(1.0, 0.0, 10.0, 1.0, 1.0, Stepping.STEPPED, -1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Scale(1.0, 10.0, 10.0, 1.0, 1.0, Stepping.STEPPED, 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Scale(1.0, 0.0, 10.0, 1.0, 1.0, null, 0))
            .isInstanceOf(NullPointerException.class);
    }
}
